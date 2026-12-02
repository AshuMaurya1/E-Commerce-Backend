package com.shopsphere.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shopsphere.config.DataSourceConfig;
import com.shopsphere.config.DataSourceConfig.ParsedJdbcConfig;
import com.shopsphere.migration.H2ToPostgresMigrator.MigrationSummary;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class DataSourceAndMigrationTest {

    @Test
    void resolvesRenderPostgresUrlWithSslAndCredentials() {
        ParsedJdbcConfig cfg = DataSourceConfig.resolveConfig(
                "postgres://shopsphere_user:s3cr3t@dpg-abc123-a.oregon-postgres.render.com:5432/shopsphere_db",
                "", 5432, "shopsphere_db", "", "", true
        );
        assertThat(cfg.jdbcUrl())
                .isEqualTo("jdbc:postgresql://dpg-abc123-a.oregon-postgres.render.com:5432/shopsphere_db?sslmode=require");
        assertThat(cfg.username()).isEqualTo("shopsphere_user");
        assertThat(cfg.password()).isEqualTo("s3cr3t");
    }

    @Test
    void resolvesJdbcPostgresUrlAndThrowsWhenUnconfigured() {
        ParsedJdbcConfig cfg = DataSourceConfig.resolveConfig(
                "jdbc:postgresql://localhost:5432/shopsphere_db",
                "", 5432, "", "u", "p", false
        );
        assertThat(cfg.jdbcUrl()).isEqualTo("jdbc:postgresql://localhost:5432/shopsphere_db?sslmode=disable");

        assertThatThrownBy(() -> DataSourceConfig.resolveConfig("", "", 5432, "db", "", "", true))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void migratesUsersPreservingIdsHashesRolesAndHandlesDuplicatesIdempotently() throws Exception {
        String srcUrl = "jdbc:h2:mem:mig_src_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        String dstUrl = "jdbc:h2:mem:mig_dst_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        Flyway.configure().dataSource(srcUrl, "sa", "").locations("classpath:db/migration/h2").load().migrate();
        Flyway.configure().dataSource(dstUrl, "sa", "").locations("classpath:db/migration/h2").load().migrate();

        String bcryptHash = new BCryptPasswordEncoder(12).encode("ExistingPass123");

        try (Connection src = DriverManager.getConnection(srcUrl, "sa", "");
             Connection dst = DriverManager.getConnection(dstUrl, "sa", "")) {

            try (Statement st = src.createStatement()) {
                st.execute("""
                        INSERT INTO users (id, full_name, email, password_hash, phone, role, active, status, token_version)
                        VALUES
                          (1, 'Admin User', 'admin@test.local', '%s', '9999999999', 'ADMIN', TRUE, 'ACTIVE', 0),
                          (97, 'Ashu Maurya', 'ashu@test.local', '%s', NULL, 'CUSTOMER', TRUE, 'ACTIVE', 0)
                        """.formatted(bcryptHash, bcryptHash));
            }

            // Pre-insert duplicate email in target to verify duplicate protection
            try (Statement st = dst.createStatement()) {
                st.execute("""
                        INSERT INTO users (id, full_name, email, password_hash, role, active, status, token_version)
                        VALUES (500, 'Existing Ashu', 'ashu@test.local', '%s', 'CUSTOMER', TRUE, 'ACTIVE', 0)
                        """.formatted(bcryptHash));
            }

            MigrationSummary firstRun = H2ToPostgresMigrator.migrate(src, dst, false);
            assertThat(firstRun.usersRead()).isEqualTo(2);
            assertThat(firstRun.usersInserted()).isEqualTo(1);
            assertThat(firstRun.usersSkippedDuplicate()).isEqualTo(1);
            assertThat(firstRun.usersFailed()).isEqualTo(0);

            // Second run must be completely idempotent
            MigrationSummary secondRun = H2ToPostgresMigrator.migrate(src, dst, false);
            assertThat(secondRun.usersInserted()).isEqualTo(0);
            assertThat(secondRun.usersSkippedDuplicate()).isEqualTo(2);

            try (Statement st = dst.createStatement();
                 ResultSet rs = st.executeQuery("SELECT id, email, password_hash, role, status FROM users WHERE id = 1")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("email")).isEqualTo("admin@test.local");
                assertThat(rs.getString("password_hash")).isEqualTo(bcryptHash);
                assertThat(rs.getString("role")).isEqualTo("ADMIN");
                assertThat(rs.getString("status")).isEqualTo("ACTIVE");
            }
        }
    }
}
