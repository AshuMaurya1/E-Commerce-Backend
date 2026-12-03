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
    void resolvesNeonPostgresUrlWithSslAndCredentials() {
        ParsedJdbcConfig cfg = DataSourceConfig.resolveConfig(
                "postgresql://shopsphere_owner:s3cr3t@ep-example-pooler.us-east-2.aws.neon.tech/neondb?sslmode=require",
                "", 5432, "", "", "", true
        );

        assertThat(cfg.jdbcUrl()).isEqualTo(
                "jdbc:postgresql://ep-example-pooler.us-east-2.aws.neon.tech:5432/neondb?sslmode=require");
        assertThat(cfg.username()).isEqualTo("shopsphere_owner");
        assertThat(cfg.password()).isEqualTo("s3cr3t");
    }

    @Test
    void resolvesJdbcUrlAndDiscreteCredentialsAndThrowsWhenUnconfigured() {
        ParsedJdbcConfig cfg = DataSourceConfig.resolveConfig(
                "jdbc:postgresql://ep-example.neon.tech/neondb?sslmode=require",
                "", 5432, "", "shopsphere_owner", "secret", true
        );
        assertThat(cfg.jdbcUrl()).isEqualTo("jdbc:postgresql://ep-example.neon.tech/neondb?sslmode=require");
        assertThat(cfg.username()).isEqualTo("shopsphere_owner");
        assertThat(cfg.password()).isEqualTo("secret");

        assertThatThrownBy(() -> DataSourceConfig.resolveConfig("", "", 5432, "db", "", "", true))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void migratesAllDurableTablesAdditivelyAndIsIdempotent() throws Exception {
        String suffix = Long.toString(System.nanoTime());
        String srcUrl = "jdbc:h2:mem:mig_src_" + suffix + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        String dstUrl = "jdbc:h2:mem:mig_dst_" + suffix + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        migrateSchema(srcUrl);
        migrateSchema(dstUrl);

        try (Connection source = DriverManager.getConnection(srcUrl, "sa", "");
             Connection target = DriverManager.getConnection(dstUrl, "sa", "")) {
            insertRepresentativeCommerceData(source);

            MigrationSummary preview = H2ToPostgresMigrator.migrate(source, target, false, false);
            assertThat(preview.totalInsertedRows()).isEqualTo(17);
            assertThat(preview.refreshTokensNotMigrated()).isEqualTo(1);
            assertThat(count(target, "users")).isZero();
            assertThat(count(target, "products")).isZero();

            MigrationSummary applied = H2ToPostgresMigrator.migrate(source, target, false, true);
            assertThat(applied.totalInsertedRows()).isEqualTo(17);
            assertThat(applied.tables()).containsKeys(
                    "users", "categories", "coupons", "products", "product_images", "carts",
                    "cart_items", "addresses", "orders", "order_items", "payments", "reviews",
                    "wishlist_items", "inventory_logs", "order_status_history", "audit_logs",
                    "newsletter_subscribers");
            assertThat(count(target, "users")).isEqualTo(1);
            assertThat(count(target, "products")).isEqualTo(1);
            assertThat(count(target, "orders")).isEqualTo(1);
            assertThat(count(target, "order_items")).isEqualTo(1);
            assertThat(count(target, "payments")).isEqualTo(1);
            assertThat(count(target, "refresh_tokens")).isZero();
            assertThat(readString(source, "SELECT password_hash FROM users WHERE id = 1"))
                    .isEqualTo(readString(target, "SELECT password_hash FROM users WHERE id = 1"));

            MigrationSummary repeated = H2ToPostgresMigrator.migrate(source, target, false, true);
            assertThat(repeated.totalInsertedRows()).isZero();
            assertThat(repeated.tables().values()).allSatisfy(
                    stats -> assertThat(stats.alreadyPresentRows()).isEqualTo(stats.sourceRows()));
            assertThat(count(target, "products")).isEqualTo(1);
        }
    }

    @Test
    void conflictingTargetRowsAbortWithoutOverwritingOrPartialImport() throws Exception {
        String suffix = Long.toString(System.nanoTime());
        String srcUrl = "jdbc:h2:mem:mig_conflict_src_" + suffix + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        String dstUrl = "jdbc:h2:mem:mig_conflict_dst_" + suffix + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        migrateSchema(srcUrl);
        migrateSchema(dstUrl);

        try (Connection source = DriverManager.getConnection(srcUrl, "sa", "");
             Connection target = DriverManager.getConnection(dstUrl, "sa", "")) {
            insertRepresentativeCommerceData(source);
            try (Statement statement = target.createStatement()) {
                statement.executeUpdate("""
                        INSERT INTO users (id, full_name, email, password_hash, role, active, status, token_version)
                        VALUES (1, 'Different User', 'different@example.test', 'hash', 'CUSTOMER', TRUE, 'ACTIVE', 0)
                        """);
            }

            assertThatThrownBy(() -> H2ToPostgresMigrator.migrate(source, target, false, true))
                    .isInstanceOf(java.sql.SQLException.class)
                    .hasMessageContaining("Target conflict in users");
            assertThat(count(target, "users")).isEqualTo(1);
            assertThat(count(target, "categories")).isZero();
            try (Statement statement = target.createStatement();
                 ResultSet result = statement.executeQuery("SELECT full_name FROM users WHERE id = 1")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString(1)).isEqualTo("Different User");
            }
        }
    }

    @Test
    void caseInsensitiveEmailConflictAbortsInsteadOfCreatingDuplicateUser() throws Exception {
        String suffix = Long.toString(System.nanoTime());
        String srcUrl = "jdbc:h2:mem:mig_email_src_" + suffix + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        String dstUrl = "jdbc:h2:mem:mig_email_dst_" + suffix + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        migrateSchema(srcUrl);
        migrateSchema(dstUrl);

        try (Connection source = DriverManager.getConnection(srcUrl, "sa", "");
             Connection target = DriverManager.getConnection(dstUrl, "sa", "")) {
            insertRepresentativeCommerceData(source);
            try (Statement statement = target.createStatement()) {
                statement.executeUpdate("""
                        INSERT INTO users (id, full_name, email, password_hash, role, active, status, token_version)
                        VALUES (999, 'Existing User', 'EXISTING@example.test', 'hash', 'CUSTOMER', TRUE, 'ACTIVE', 0)
                        """);
            }

            assertThatThrownBy(() -> H2ToPostgresMigrator.migrate(source, target, false, true))
                    .isInstanceOf(java.sql.SQLException.class)
                    .hasMessageContaining("Case-insensitive email conflict");
            assertThat(count(target, "users")).isEqualTo(1);
            assertThat(count(target, "categories")).isZero();
        }
    }

    @Test
    void postgresFlywaySchemaAcceptsImportedCommerceRowsInPostgresCompatibilityMode() throws Exception {
        String suffix = Long.toString(System.nanoTime());
        String srcUrl = "jdbc:h2:mem:pg_schema_src_" + suffix + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        String dstUrl = "jdbc:h2:mem:pg_schema_dst_" + suffix + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        migrateSchema(srcUrl);
        Flyway.configure().dataSource(dstUrl, "sa", "")
                .locations("classpath:db/migration/postgresql").load().migrate();

        try (Connection source = DriverManager.getConnection(srcUrl, "sa", "");
             Connection target = DriverManager.getConnection(dstUrl, "sa", "")) {
            insertRepresentativeCommerceData(source);
            MigrationSummary summary = H2ToPostgresMigrator.migrate(source, target, false, true);
            assertThat(summary.totalInsertedRows()).isEqualTo(17);
            assertThat(count(target, "products")).isEqualTo(1);
            assertThat(count(target, "cart_items")).isEqualTo(1);
            assertThat(count(target, "payments")).isEqualTo(1);
        }
    }

    private static void migrateSchema(String url) {
        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration/h2").load().migrate();
    }

    private static long count(Connection connection, String table) throws Exception {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            result.next();
            return result.getLong(1);
        }
    }

    private static String readString(Connection connection, String sql) throws Exception {
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            result.next();
            return result.getString(1);
        }
    }

    private static void insertRepresentativeCommerceData(Connection connection) throws Exception {
        String passwordHash = new BCryptPasswordEncoder(4).encode("ExistingPass123");
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    INSERT INTO users (id, full_name, email, password_hash, role, active, status, token_version)
                    VALUES (1, 'Existing User', 'existing@example.test', '%s', 'CUSTOMER', TRUE, 'ACTIVE', 0)
                    """.formatted(passwordHash));
            statement.executeUpdate("INSERT INTO categories (id, name, slug, active, display_order) VALUES (2, 'Audio', 'audio', TRUE, 1)");
            statement.executeUpdate("""
                    INSERT INTO coupons (id, code, discount_type, discount_value, expires_at)
                    VALUES (3, 'SAVE10', 'PERCENTAGE', 10.00, TIMESTAMP '2030-01-01 00:00:00')
                    """);
            statement.executeUpdate("""
                    INSERT INTO products (id, category_id, name, slug, sku, description, price, stock_quantity)
                    VALUES (4, 2, 'Sample Headphones', 'sample-headphones', 'SAMPLE-001', 'Headphones', 100.00, 8)
                    """);
            statement.executeUpdate("INSERT INTO product_images (id, product_id, image_url) VALUES (5, 4, 'https://images.test/headphones.jpg')");
            statement.executeUpdate("INSERT INTO carts (id, user_id) VALUES (6, 1)");
            statement.executeUpdate("INSERT INTO cart_items (id, cart_id, product_id, quantity) VALUES (7, 6, 4, 2)");
            statement.executeUpdate("""
                    INSERT INTO addresses (id, user_id, recipient_name, phone, line1, city, state, postal_code, country, label)
                    VALUES (8, 1, 'Existing User', '9999999999', '1 Test Road', 'Pune', 'MH', '411001', 'India', 'Home')
                    """);
            statement.executeUpdate("""
                    INSERT INTO orders (id, order_number, user_id, coupon_id, status, payment_method, subtotal, total_amount,
                        shipping_recipient, shipping_phone, shipping_line1, shipping_city, shipping_state, shipping_postal_code,
                        shipping_country)
                    VALUES (9, 'SS-TEST-0009', 1, 3, 'PLACED', 'COD', 200.00, 200.00,
                        'Existing User', '9999999999', '1 Test Road', 'Pune', 'MH', '411001', 'India')
                    """);
            statement.executeUpdate("""
                    INSERT INTO order_items (id, order_id, product_id, product_name_snapshot, product_sku_snapshot,
                        unit_price_snapshot, quantity, line_total)
                    VALUES (10, 9, 4, 'Sample Headphones', 'SAMPLE-001', 100.00, 2, 200.00)
                    """);
            statement.executeUpdate("INSERT INTO payments (id, order_id, amount) VALUES (11, 9, 200.00)");
            statement.executeUpdate("INSERT INTO reviews (id, product_id, user_id, rating, comment) VALUES (12, 4, 1, 5, 'Good')");
            statement.executeUpdate("INSERT INTO wishlist_items (id, user_id, product_id) VALUES (13, 1, 4)");
            statement.executeUpdate("""
                    INSERT INTO inventory_logs (id, product_id, order_id, actor_user_id, action_type,
                        quantity_delta, previous_stock, new_stock)
                    VALUES (14, 4, 9, 1, 'INITIAL_SEED', 8, 0, 8)
                    """);
            statement.executeUpdate("INSERT INTO order_status_history (id, order_id, to_status, changed_by_user_id) VALUES (15, 9, 'PLACED', 1)");
            statement.executeUpdate("INSERT INTO audit_logs (id, actor_user_id, action_type, outcome) VALUES (16, 1, 'LOGIN', 'SUCCESS')");
            statement.executeUpdate("INSERT INTO newsletter_subscribers (id, email) VALUES (17, 'news@example.test')");
            statement.executeUpdate("""
                    INSERT INTO refresh_tokens (id, user_id, token_hash, expires_at)
                    VALUES (18, 1, 'ephemeral-token-hash', TIMESTAMP '2030-01-01 00:00:00')
                    """);
        }
    }
}
