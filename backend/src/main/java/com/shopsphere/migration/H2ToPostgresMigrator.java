package com.shopsphere.migration;

import com.shopsphere.config.DataSourceConfig;
import com.shopsphere.config.DataSourceConfig.ParsedJdbcConfig;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Transactional, idempotent H2-to-PostgreSQL data migration utility.
 * Preserves user IDs, unique emails, BCrypt password hashes (without rehashing),
 * valid roles, account statuses, and related e-commerce entities.
 *
 * Usage:
 *   java -cp ... com.shopsphere.migration.H2ToPostgresMigrator <h2FilePathNoExt> <postgresExternalUrl>
 */
public class H2ToPostgresMigrator {

    private static final Logger log = LoggerFactory.getLogger(H2ToPostgresMigrator.class);

    public record MigrationSummary(
            int usersRead,
            int usersInserted,
            int usersSkippedDuplicate,
            int usersFailed,
            int categoriesInserted,
            int productsInserted,
            int productImagesInserted,
            int cartsInserted,
            int addressesInserted,
            int ordersInserted,
            int inventoryLogsInserted
    ) {}

    public static void main(String[] args) throws Exception {
        String h2Path = args.length > 0 ? args[0] : "./data/shopsphere_dev";
        String pgUrlRaw = args.length > 1 ? args[1] : System.getenv("DATABASE_URL");
        if (pgUrlRaw == null || pgUrlRaw.isBlank()) {
            throw new IllegalArgumentException("Target PostgreSQL URL must be passed as arg[1] or DATABASE_URL env var");
        }

        String h2Jdbc = "jdbc:h2:file:" + h2Path + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;ACCESS_MODE_DATA=r";
        ParsedJdbcConfig pgConfig = DataSourceConfig.resolveConfig(
                pgUrlRaw, "", 5432, "shopsphere_db",
                System.getenv().getOrDefault("DB_USERNAME", ""),
                System.getenv().getOrDefault("DB_PASSWORD", ""),
                true
        );

        try (Connection h2 = DriverManager.getConnection(h2Jdbc, "sa", "");
             Connection pg = DriverManager.getConnection(pgConfig.jdbcUrl(), pgConfig.username(), pgConfig.password())) {
            MigrationSummary summary = migrate(h2, pg, true);
            log.info("Migration completed successfully: {}", summary);
        }
    }

    public static MigrationSummary migrate(Connection source, Connection target, boolean isPostgres) throws SQLException {
        boolean prevAutoCommit = target.getAutoCommit();
        target.setAutoCommit(false);
        try {
            Map<Long, Long> userIdMap = new HashMap<>();
            int[] userStats = migrateUsers(source, target, userIdMap);
            int categoriesInserted = migrateCategories(source, target);
            int productsInserted = migrateProducts(source, target);
            int productImagesInserted = migrateProductImages(source, target);
            int cartsInserted = migrateCarts(source, target, userIdMap);
            int addressesInserted = migrateAddresses(source, target, userIdMap);
            int ordersInserted = migrateOrders(source, target, userIdMap);
            int inventoryLogsInserted = migrateInventoryLogs(source, target, userIdMap);

            if (isPostgres) {
                resetPostgresSequences(target);
            }

            target.commit();
            return new MigrationSummary(
                    userStats[0],
                    userStats[1],
                    userStats[2],
                    userStats[3],
                    categoriesInserted,
                    productsInserted,
                    productImagesInserted,
                    cartsInserted,
                    addressesInserted,
                    ordersInserted,
                    inventoryLogsInserted
            );
        } catch (SQLException | RuntimeException ex) {
            target.rollback();
            throw ex;
        } finally {
            target.setAutoCommit(prevAutoCommit);
        }
    }

    private static int[] migrateUsers(Connection source, Connection target, Map<Long, Long> userIdMap) throws SQLException {
        int read = 0, inserted = 0, skipped = 0, failed = 0;

        Map<String, Long> existingEmails = new HashMap<>();
        Set<Long> existingIds = new HashSet<>();
        try (Statement st = target.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, LOWER(email) FROM users")) {
            while (rs.next()) {
                long id = rs.getLong(1);
                String email = rs.getString(2);
                existingIds.add(id);
                if (email != null) {
                    existingEmails.put(email, id);
                }
            }
        }

        String selectSql = "SELECT id, full_name, email, password_hash, phone, role, active, created_at, updated_at FROM users ORDER BY id";
        String insertSql = """
                INSERT INTO users (id, full_name, email, password_hash, phone, role, active, status, token_version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)
                """;

        try (Statement st = source.createStatement();
             ResultSet rs = st.executeQuery(selectSql);
             PreparedStatement ps = target.prepareStatement(insertSql)) {
            while (rs.next()) {
                read++;
                long srcId = rs.getLong("id");
                String fullName = rs.getString("full_name");
                String rawEmail = rs.getString("email");
                String passwordHash = rs.getString("password_hash");
                String phone = rs.getString("phone");
                String rawRole = rs.getString("role");
                boolean active = rs.getBoolean("active");
                Timestamp createdAt = rs.getTimestamp("created_at");
                Timestamp updatedAt = rs.getTimestamp("updated_at");

                if (rawEmail == null || rawEmail.isBlank() || passwordHash == null || passwordHash.isBlank()) {
                    failed++;
                    log.warn("Skipping invalid user id={} (missing email or password_hash)", srcId);
                    continue;
                }

                String normalizedEmail = rawEmail.trim().toLowerCase();
                if (existingEmails.containsKey(normalizedEmail)) {
                    skipped++;
                    userIdMap.put(srcId, existingEmails.get(normalizedEmail));
                    log.info("Skipping duplicate email {} (source id={}, target id={})",
                            normalizedEmail, srcId, existingEmails.get(normalizedEmail));
                    continue;
                }
                if (existingIds.contains(srcId)) {
                    skipped++;
                    userIdMap.put(srcId, srcId);
                    log.info("Skipping existing user id={}", srcId);
                    continue;
                }

                String safeName = (fullName == null || fullName.isBlank()) ? "ShopSphere User" : fullName.trim();
                String safeRole = normalizeRole(rawRole);
                String safeStatus = active ? "ACTIVE" : "INACTIVE";
                Timestamp now = new Timestamp(System.currentTimeMillis());

                ps.setLong(1, srcId);
                ps.setString(2, safeName);
                ps.setString(3, normalizedEmail);
                ps.setString(4, passwordHash); // Preserve BCrypt hash without rehashing
                if (phone == null || phone.isBlank()) {
                    ps.setNull(5, Types.VARCHAR);
                } else {
                    ps.setString(5, phone.trim());
                }
                ps.setString(6, safeRole);
                ps.setBoolean(7, active);
                ps.setString(8, safeStatus);
                ps.setTimestamp(9, createdAt != null ? createdAt : now);
                ps.setTimestamp(10, updatedAt != null ? updatedAt : (createdAt != null ? createdAt : now));
                ps.executeUpdate();

                existingEmails.put(normalizedEmail, srcId);
                existingIds.add(srcId);
                userIdMap.put(srcId, srcId);
                inserted++;
            }
        }
        return new int[]{read, inserted, skipped, failed};
    }

    private static String normalizeRole(String rawRole) {
        if (rawRole == null) return "CUSTOMER";
        return switch (rawRole.trim().toUpperCase()) {
            case "ADMIN" -> "ADMIN";
            case "SUPERADMIN" -> "SUPERADMIN";
            default -> "CUSTOMER";
        };
    }

    private static int migrateCategories(Connection source, Connection target) throws SQLException {
        Set<Long> existing = fetchIds(target, "categories");
        int count = 0;
        String sql = "SELECT id, name, slug, description, image_url, parent_id, active, display_order, created_at, updated_at FROM categories ORDER BY id";
        String ins = "INSERT INTO categories (id, name, slug, description, image_url, parent_id, active, display_order, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Statement st = source.createStatement(); ResultSet rs = st.executeQuery(sql); PreparedStatement ps = target.prepareStatement(ins)) {
            while (rs.next()) {
                long id = rs.getLong("id");
                if (existing.contains(id)) continue;
                ps.setLong(1, id);
                ps.setString(2, rs.getString("name"));
                ps.setString(3, rs.getString("slug"));
                ps.setString(4, rs.getString("description"));
                ps.setString(5, rs.getString("image_url"));
                long parentId = rs.getLong("parent_id");
                if (rs.wasNull()) ps.setNull(6, Types.BIGINT); else ps.setLong(6, parentId);
                ps.setBoolean(7, rs.getBoolean("active"));
                ps.setInt(8, rs.getInt("display_order"));
                ps.setTimestamp(9, rs.getTimestamp("created_at"));
                ps.setTimestamp(10, rs.getTimestamp("updated_at"));
                ps.executeUpdate();
                existing.add(id);
                count++;
            }
        }
        return count;
    }

    private static int migrateProducts(Connection source, Connection target) throws SQLException {
        Set<Long> existing = fetchIds(target, "products");
        int count = 0;
        String sql = "SELECT id, category_id, name, slug, sku, brand, short_description, description, price, discount_price, stock_quantity, low_stock_threshold, featured, trending, active, average_rating, review_count, sold_count, version, created_at, updated_at FROM products ORDER BY id";
        String ins = "INSERT INTO products (id, category_id, name, slug, sku, brand, short_description, description, price, discount_price, stock_quantity, low_stock_threshold, featured, trending, active, average_rating, review_count, sold_count, version, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Statement st = source.createStatement(); ResultSet rs = st.executeQuery(sql); PreparedStatement ps = target.prepareStatement(ins)) {
            while (rs.next()) {
                long id = rs.getLong("id");
                if (existing.contains(id)) continue;
                ps.setLong(1, id);
                ps.setLong(2, rs.getLong("category_id"));
                ps.setString(3, rs.getString("name"));
                ps.setString(4, rs.getString("slug"));
                ps.setString(5, rs.getString("sku"));
                ps.setString(6, rs.getString("brand"));
                ps.setString(7, rs.getString("short_description"));
                ps.setString(8, rs.getString("description"));
                ps.setBigDecimal(9, rs.getBigDecimal("price"));
                ps.setBigDecimal(10, rs.getBigDecimal("discount_price"));
                ps.setInt(11, rs.getInt("stock_quantity"));
                ps.setInt(12, rs.getInt("low_stock_threshold"));
                ps.setBoolean(13, rs.getBoolean("featured"));
                ps.setBoolean(14, rs.getBoolean("trending"));
                ps.setBoolean(15, rs.getBoolean("active"));
                ps.setBigDecimal(16, rs.getBigDecimal("average_rating"));
                ps.setInt(17, rs.getInt("review_count"));
                ps.setInt(18, rs.getInt("sold_count"));
                ps.setLong(19, rs.getLong("version"));
                ps.setTimestamp(20, rs.getTimestamp("created_at"));
                ps.setTimestamp(21, rs.getTimestamp("updated_at"));
                ps.executeUpdate();
                existing.add(id);
                count++;
            }
        }
        return count;
    }

    private static int migrateProductImages(Connection source, Connection target) throws SQLException {
        Set<Long> existing = fetchIds(target, "product_images");
        int count = 0;
        String sql = "SELECT id, product_id, image_url, alt_text, is_primary, sort_order, created_at, imagekit_file_id FROM product_images ORDER BY id";
        String ins = "INSERT INTO product_images (id, product_id, image_url, alt_text, is_primary, sort_order, created_at, imagekit_file_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        try (Statement st = source.createStatement(); ResultSet rs = st.executeQuery(sql); PreparedStatement ps = target.prepareStatement(ins)) {
            while (rs.next()) {
                long id = rs.getLong("id");
                if (existing.contains(id)) continue;
                ps.setLong(1, id);
                ps.setLong(2, rs.getLong("product_id"));
                ps.setString(3, rs.getString("image_url"));
                ps.setString(4, rs.getString("alt_text"));
                ps.setBoolean(5, rs.getBoolean("is_primary"));
                ps.setInt(6, rs.getInt("sort_order"));
                ps.setTimestamp(7, rs.getTimestamp("created_at"));
                ps.setString(8, rs.getString("imagekit_file_id"));
                ps.executeUpdate();
                existing.add(id);
                count++;
            }
        }
        return count;
    }

    private static int migrateCarts(Connection source, Connection target, Map<Long, Long> userIdMap) throws SQLException {
        Set<Long> existingIds = fetchIds(target, "carts");
        Set<Long> existingUsers = new HashSet<>();
        try (Statement st = target.createStatement(); ResultSet rs = st.executeQuery("SELECT user_id FROM carts")) {
            while (rs.next()) existingUsers.add(rs.getLong(1));
        }
        int count = 0;
        String sql = "SELECT id, user_id, coupon_code, created_at, updated_at FROM carts ORDER BY id";
        String ins = "INSERT INTO carts (id, user_id, coupon_code, created_at, updated_at) VALUES (?, ?, ?, ?, ?)";
        try (Statement st = source.createStatement(); ResultSet rs = st.executeQuery(sql); PreparedStatement ps = target.prepareStatement(ins)) {
            while (rs.next()) {
                long id = rs.getLong("id");
                long mappedUser = userIdMap.getOrDefault(rs.getLong("user_id"), rs.getLong("user_id"));
                if (existingIds.contains(id) || existingUsers.contains(mappedUser)) continue;
                ps.setLong(1, id);
                ps.setLong(2, mappedUser);
                ps.setString(3, rs.getString("coupon_code"));
                ps.setTimestamp(4, rs.getTimestamp("created_at"));
                ps.setTimestamp(5, rs.getTimestamp("updated_at"));
                ps.executeUpdate();
                existingIds.add(id);
                existingUsers.add(mappedUser);
                count++;
            }
        }
        return count;
    }

    private static int migrateAddresses(Connection source, Connection target, Map<Long, Long> userIdMap) throws SQLException {
        Set<Long> existing = fetchIds(target, "addresses");
        int count = 0;
        String sql = "SELECT id, user_id, recipient_name, phone, line1, line2, city, state, postal_code, country, label, is_default, created_at, updated_at FROM addresses ORDER BY id";
        String ins = "INSERT INTO addresses (id, user_id, recipient_name, phone, line1, line2, city, state, postal_code, country, label, is_default, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Statement st = source.createStatement(); ResultSet rs = st.executeQuery(sql); PreparedStatement ps = target.prepareStatement(ins)) {
            while (rs.next()) {
                long id = rs.getLong("id");
                if (existing.contains(id)) continue;
                long mappedUser = userIdMap.getOrDefault(rs.getLong("user_id"), rs.getLong("user_id"));
                ps.setLong(1, id);
                ps.setLong(2, mappedUser);
                ps.setString(3, rs.getString("recipient_name"));
                ps.setString(4, rs.getString("phone"));
                ps.setString(5, rs.getString("line1"));
                ps.setString(6, rs.getString("line2"));
                ps.setString(7, rs.getString("city"));
                ps.setString(8, rs.getString("state"));
                ps.setString(9, rs.getString("postal_code"));
                ps.setString(10, rs.getString("country"));
                ps.setString(11, rs.getString("label"));
                ps.setBoolean(12, rs.getBoolean("is_default"));
                ps.setTimestamp(13, rs.getTimestamp("created_at"));
                ps.setTimestamp(14, rs.getTimestamp("updated_at"));
                ps.executeUpdate();
                existing.add(id);
                count++;
            }
        }
        return count;
    }

    private static int migrateOrders(Connection source, Connection target, Map<Long, Long> userIdMap) throws SQLException {
        Set<Long> existing = fetchIds(target, "orders");
        int count = 0;
        String sql = "SELECT id, order_number, user_id, coupon_id, coupon_code, status, payment_method, payment_status, subtotal, discount_amount, shipping_fee, total_amount, shipping_recipient, shipping_phone, shipping_line1, shipping_line2, shipping_city, shipping_state, shipping_postal_code, shipping_country, customer_note, cancellation_reason, return_reason, inventory_reserved, expires_at, created_at, updated_at FROM orders ORDER BY id";
        String ins = "INSERT INTO orders (id, order_number, user_id, coupon_id, coupon_code, status, payment_method, payment_status, subtotal, discount_amount, shipping_fee, total_amount, shipping_recipient, shipping_phone, shipping_line1, shipping_line2, shipping_city, shipping_state, shipping_postal_code, shipping_country, customer_note, cancellation_reason, return_reason, inventory_reserved, expires_at, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Statement st = source.createStatement(); ResultSet rs = st.executeQuery(sql); PreparedStatement ps = target.prepareStatement(ins)) {
            while (rs.next()) {
                long id = rs.getLong("id");
                if (existing.contains(id)) continue;
                long mappedUser = userIdMap.getOrDefault(rs.getLong("user_id"), rs.getLong("user_id"));
                ps.setLong(1, id);
                ps.setString(2, rs.getString("order_number"));
                ps.setLong(3, mappedUser);
                long couponId = rs.getLong("coupon_id");
                if (rs.wasNull()) ps.setNull(4, Types.BIGINT); else ps.setLong(4, couponId);
                ps.setString(5, rs.getString("coupon_code"));
                ps.setString(6, rs.getString("status"));
                ps.setString(7, rs.getString("payment_method"));
                ps.setString(8, rs.getString("payment_status"));
                ps.setBigDecimal(9, rs.getBigDecimal("subtotal"));
                ps.setBigDecimal(10, rs.getBigDecimal("discount_amount"));
                ps.setBigDecimal(11, rs.getBigDecimal("shipping_fee"));
                ps.setBigDecimal(12, rs.getBigDecimal("total_amount"));
                ps.setString(13, rs.getString("shipping_recipient"));
                ps.setString(14, rs.getString("shipping_phone"));
                ps.setString(15, rs.getString("shipping_line1"));
                ps.setString(16, rs.getString("shipping_line2"));
                ps.setString(17, rs.getString("shipping_city"));
                ps.setString(18, rs.getString("shipping_state"));
                ps.setString(19, rs.getString("shipping_postal_code"));
                ps.setString(20, rs.getString("shipping_country"));
                ps.setString(21, rs.getString("customer_note"));
                ps.setString(22, rs.getString("cancellation_reason"));
                ps.setString(23, rs.getString("return_reason"));
                ps.setBoolean(24, rs.getBoolean("inventory_reserved"));
                ps.setTimestamp(25, rs.getTimestamp("expires_at"));
                ps.setTimestamp(26, rs.getTimestamp("created_at"));
                ps.setTimestamp(27, rs.getTimestamp("updated_at"));
                ps.executeUpdate();
                existing.add(id);
                count++;
            }
        }
        return count;
    }

    private static int migrateInventoryLogs(Connection source, Connection target, Map<Long, Long> userIdMap) throws SQLException {
        Set<Long> existing = fetchIds(target, "inventory_logs");
        int count = 0;
        String sql = "SELECT id, product_id, order_id, actor_user_id, action_type, quantity_delta, previous_stock, new_stock, note, created_at FROM inventory_logs ORDER BY id";
        String ins = "INSERT INTO inventory_logs (id, product_id, order_id, actor_user_id, action_type, quantity_delta, previous_stock, new_stock, note, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Statement st = source.createStatement(); ResultSet rs = st.executeQuery(sql); PreparedStatement ps = target.prepareStatement(ins)) {
            while (rs.next()) {
                long id = rs.getLong("id");
                if (existing.contains(id)) continue;
                ps.setLong(1, id);
                ps.setLong(2, rs.getLong("product_id"));
                long orderId = rs.getLong("order_id");
                if (rs.wasNull()) ps.setNull(3, Types.BIGINT); else ps.setLong(3, orderId);
                long actorId = rs.getLong("actor_user_id");
                if (rs.wasNull()) ps.setNull(4, Types.BIGINT); else ps.setLong(4, userIdMap.getOrDefault(actorId, actorId));
                ps.setString(5, rs.getString("action_type"));
                ps.setInt(6, rs.getInt("quantity_delta"));
                ps.setInt(7, rs.getInt("previous_stock"));
                ps.setInt(8, rs.getInt("new_stock"));
                ps.setString(9, rs.getString("note"));
                ps.setTimestamp(10, rs.getTimestamp("created_at"));
                ps.executeUpdate();
                existing.add(id);
                count++;
            }
        }
        return count;
    }

    private static Set<Long> fetchIds(Connection conn, String table) throws SQLException {
        Set<Long> ids = new HashSet<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT id FROM " + table)) {
            while (rs.next()) {
                ids.add(rs.getLong(1));
            }
        }
        return ids;
    }

    private static void resetPostgresSequences(Connection pg) throws SQLException {
        String[] tables = {
                "users", "categories", "products", "product_images", "carts",
                "addresses", "orders", "inventory_logs", "audit_logs"
        };
        try (Statement st = pg.createStatement()) {
            for (String table : tables) {
                st.execute(String.format(
                        "SELECT setval(pg_get_serial_sequence('%s', 'id'), COALESCE((SELECT MAX(id) FROM %s), 1), (SELECT COUNT(*) > 0 FROM %s))",
                        table, table, table
                ));
            }
        }
    }
}
