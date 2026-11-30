package com.shopsphere.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;

import javax.sql.DataSource;

/**
 * Explicit DataSource configuration for MySQL/TiDB.
 * All connection properties are sourced from environment variables.
 * Active in 'prod' profile; 'dev' profile uses local H2 database in MySQL mode.
 */
@Configuration
@Profile("prod")
public class DataSourceConfig {

    @Value("${DB_HOST}")
    private String dbHost;

    @Value("${DB_PORT:3306}")
    private int dbPort;

    @Value("${DB_NAME}")
    private String dbName;

    @Value("${DB_USERNAME}")
    private String dbUsername;

    @Value("${DB_PASSWORD}")
    private String dbPassword;

    /**
     * Build the JDBC URL. TLS is enabled by default; set DB_TLS=false for local dev without TLS.
     */
    private String jdbcUrl() {
        boolean tls = Boolean.parseBoolean(System.getenv().getOrDefault("DB_TLS", "true"));
        if (tls) {
            return String.format(
                    "jdbc:mysql://%s:%d/%s?useSSL=true&requireSSL=true&sslMode=VERIFY_IDENTITY"
                    + "&enabledTLSProtocols=TLSv1.2,TLSv1.3&allowPublicKeyRetrieval=false&serverTimezone=UTC",
                    dbHost, dbPort, dbName);
        } else {
            return String.format("jdbc:mysql://%s:%d/%s?useSSL=false&serverTimezone=UTC", dbHost, dbPort, dbName);
        }
    }

    @Bean
    @Primary
    public DataSource dataSource() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl());
        config.setUsername(dbUsername);
        config.setPassword(dbPassword);
        config.setDriverClassName("com.mysql.cj.jdbc.Driver");
        config.setMaximumPoolSize(5);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(30_000);
        return new HikariDataSource(config);
    }
}
