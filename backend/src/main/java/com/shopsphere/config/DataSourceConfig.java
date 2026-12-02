package com.shopsphere.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;

/**
 * Explicit DataSource configuration for Render PostgreSQL in production.
 * Supports Render's DATABASE_URL (postgres://, postgresql://, or jdbc:postgresql://)
 * as well as separate DB_HOST / DB_PORT / DB_NAME / DB_USERNAME / DB_PASSWORD variables.
 */
@Configuration
@Profile("prod")
public class DataSourceConfig {

    @Value("${DATABASE_URL:}")
    private String databaseUrl;

    @Value("${DB_HOST:}")
    private String dbHost;

    @Value("${DB_PORT:5432}")
    private int dbPort;

    @Value("${DB_NAME:shopsphere_db}")
    private String dbName;

    @Value("${DB_USERNAME:}")
    private String dbUsername;

    @Value("${DB_PASSWORD:}")
    private String dbPassword;

    @Value("${DB_TLS:true}")
    private boolean dbTls;

    public record ParsedJdbcConfig(String jdbcUrl, String username, String password) {}

    public static ParsedJdbcConfig resolveConfig(
            String databaseUrl,
            String dbHost,
            int dbPort,
            String dbName,
            String dbUsername,
            String dbPassword,
            boolean dbTls
    ) {
        String resolvedUrl = databaseUrl != null ? databaseUrl.trim() : "";
        String resolvedUser = dbUsername != null ? dbUsername.trim() : "";
        String resolvedPass = dbPassword != null ? dbPassword : "";

        if (!resolvedUrl.isEmpty()) {
            if (resolvedUrl.startsWith("jdbc:postgresql://")) {
                String jdbc = appendSslModeIfMissing(resolvedUrl, dbTls);
                return new ParsedJdbcConfig(jdbc, resolvedUser, resolvedPass);
            }
            if (resolvedUrl.startsWith("postgres://") || resolvedUrl.startsWith("postgresql://")) {
                String normalized = resolvedUrl.startsWith("postgres://")
                        ? "postgresql://" + resolvedUrl.substring("postgres://".length())
                        : resolvedUrl;
                URI uri = URI.create(normalized);
                String host = uri.getHost();
                if (host == null || host.isBlank()) {
                    throw new IllegalStateException("DATABASE_URL is missing host");
                }
                int port = uri.getPort() > 0 ? uri.getPort() : 5432;
                String path = uri.getPath() != null ? uri.getPath().replaceFirst("^/", "") : "";
                if (path.isBlank()) {
                    throw new IllegalStateException("DATABASE_URL is missing database name");
                }

                String userInfo = uri.getRawUserInfo();
                if (userInfo != null && !userInfo.isBlank()) {
                    String[] parts = userInfo.split(":", 2);
                    if (resolvedUser.isEmpty()) {
                        resolvedUser = decode(parts[0]);
                    }
                    if (resolvedPass.isEmpty() && parts.length > 1) {
                        resolvedPass = decode(parts[1]);
                    }
                }

                String query = uri.getRawQuery();
                String baseJdbc = String.format("jdbc:postgresql://%s:%d/%s%s",
                        host, port, path, (query != null && !query.isBlank()) ? "?" + query : "");
                return new ParsedJdbcConfig(appendSslModeIfMissing(baseJdbc, dbTls), resolvedUser, resolvedPass);
            }
            throw new IllegalStateException("Unsupported DATABASE_URL scheme. Expected postgresql:// or jdbc:postgresql://");
        }

        if (dbHost == null || dbHost.isBlank()) {
            throw new IllegalStateException("Either DATABASE_URL or DB_HOST must be configured in prod profile");
        }
        int effectivePort = dbPort > 0 ? dbPort : 5432;
        String baseJdbc = String.format("jdbc:postgresql://%s:%d/%s", dbHost.trim(), effectivePort, dbName.trim());
        return new ParsedJdbcConfig(appendSslModeIfMissing(baseJdbc, dbTls), resolvedUser, resolvedPass);
    }

    private static String appendSslModeIfMissing(String jdbcUrl, boolean dbTls) {
        if (jdbcUrl.contains("sslmode=")) {
            return jdbcUrl;
        }
        String separator = jdbcUrl.contains("?") ? "&" : "?";
        return jdbcUrl + separator + (dbTls ? "sslmode=require" : "sslmode=disable");
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    @Bean
    @Primary
    public DataSource dataSource() {
        ParsedJdbcConfig resolved = resolveConfig(
                databaseUrl, dbHost, dbPort, dbName, dbUsername, dbPassword, dbTls
        );
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(resolved.jdbcUrl());
        if (resolved.username() != null && !resolved.username().isBlank()) {
            config.setUsername(resolved.username());
        }
        if (resolved.password() != null && !resolved.password().isEmpty()) {
            config.setPassword(resolved.password());
        }
        config.setDriverClassName("org.postgresql.Driver");
        config.setMaximumPoolSize(5);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(30_000);
        return new HikariDataSource(config);
    }
}
