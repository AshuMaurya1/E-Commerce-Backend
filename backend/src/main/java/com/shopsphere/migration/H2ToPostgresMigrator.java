package com.shopsphere.migration;

import com.shopsphere.config.DataSourceConfig;
import com.shopsphere.config.DataSourceConfig.ParsedJdbcConfig;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Additive H2-to-PostgreSQL migration. It never updates or deletes target rows.
 * An existing matching ID must contain the same values; conflicting IDs or
 * unique keys abort the whole transaction for operator reconciliation.
 *
 * Run against a stopped, backed-up H2 file. The target must first be initialized
 * with Flyway V1-V4. Without --apply, the command performs a transactional dry run.
 */
public final class H2ToPostgresMigrator {

    private static final Logger log = LoggerFactory.getLogger(H2ToPostgresMigrator.class);
    private static final List<String> TABLE_ORDER = List.of(
            "users",
            "categories",
            "coupons",
            "products",
            "product_images",
            "carts",
            "cart_items",
            "addresses",
            "orders",
            "order_items",
            "payments",
            "reviews",
            "wishlist_items",
            "inventory_logs",
            "order_status_history",
            "audit_logs",
            "newsletter_subscribers"
    );
    private static final String SESSION_TABLE = "refresh_tokens";

    private H2ToPostgresMigrator() {}

    public record TableSummary(int sourceRows, int insertedRows, int alreadyPresentRows) {}

    public record MigrationSummary(Map<String, TableSummary> tables, int refreshTokensNotMigrated) {
        public int totalInsertedRows() {
            return tables.values().stream().mapToInt(TableSummary::insertedRows).sum();
        }
    }

    public static void main(String[] args) throws Exception {
        Path h2Path = Path.of(args.length > 0 ? args[0] : "./data/shopsphere_dev").toAbsolutePath();
        String targetUrl = firstNonBlank(System.getenv("DB_URL"), System.getenv("DATABASE_URL"));
        if (targetUrl == null) {
            throw new IllegalArgumentException("Set DB_URL (or DATABASE_URL) to the Neon PostgreSQL connection URL.");
        }
        boolean apply = Arrays.asList(args).contains("--apply");
        String h2Base = stripH2Extension(h2Path.toString());
        String h2JdbcUrl = "jdbc:h2:file:" + h2Base + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;ACCESS_MODE_DATA=r";

        ParsedJdbcConfig pg = DataSourceConfig.resolveConfig(
                targetUrl, "", 5432, "", System.getenv().getOrDefault("DB_USERNAME", ""),
                System.getenv().getOrDefault("DB_PASSWORD", ""), true
        );

        try (Connection source = DriverManager.getConnection(h2JdbcUrl, "sa", "");
             Connection target = DriverManager.getConnection(pg.jdbcUrl(), pg.username(), pg.password())) {
            requireFlywaySchema(target);
            MigrationSummary summary = migrate(source, target, true, apply);
            log.info("{} completed: {}", apply ? "Migration" : "Dry run", summary);
            if (!apply) {
                log.info("No target rows were committed. Re-run with --apply after reviewing this report.");
            }
        }
    }

    /** Convenience overload retained for callers that explicitly request apply. */
    public static MigrationSummary migrate(Connection source, Connection target, boolean postgres) throws SQLException {
        return migrate(source, target, postgres, true);
    }

    /**
     * Copies all durable application tables in FK order. If apply is false,
     * inserts are rolled back after all constraint checks have passed.
     */
    public static MigrationSummary migrate(
            Connection source, Connection target, boolean postgres, boolean apply
    ) throws SQLException {
        boolean previousAutoCommit = target.getAutoCommit();
        target.setAutoCommit(false);
        try {
            requireSourceTables(source);
            Map<String, TableSummary> summaries = new LinkedHashMap<>();
            for (String table : TABLE_ORDER) {
                summaries.put(table, copyTable(source, target, table));
            }
            int skippedSessions = countRows(source, SESSION_TABLE);
            if (postgres && apply) {
                resetPostgresSequences(target);
            }
            if (apply) {
                target.commit();
            } else {
                target.rollback();
            }
            return new MigrationSummary(Map.copyOf(summaries), skippedSessions);
        } catch (SQLException | RuntimeException ex) {
            target.rollback();
            throw ex;
        } finally {
            target.setAutoCommit(previousAutoCommit);
        }
    }

    private static TableSummary copyTable(Connection source, Connection target, String table) throws SQLException {
        requireIdentifier(table);
        List<String> sourceColumns = columns(source, table);
        List<String> targetColumns = columns(target, table);
        if (sourceColumns.isEmpty() || targetColumns.isEmpty()) {
            throw new SQLException("Required table is missing from source or target: " + table);
        }
        Set<String> targetColumnSet = new LinkedHashSet<>(targetColumns);
        List<String> copyColumns = sourceColumns.stream().filter(targetColumnSet::contains).toList();
        if (!copyColumns.contains("id")) {
            throw new SQLException("Table " + table + " has no shared id column.");
        }
        List<String> missingSourceColumns = sourceColumns.stream().filter(c -> !targetColumnSet.contains(c)).toList();
        if (!missingSourceColumns.isEmpty()) {
            throw new SQLException("Target is missing source columns in " + table + ": " + missingSourceColumns);
        }

        String columnSql = copyColumns.stream().map(H2ToPostgresMigrator::quote).reduce((a, b) -> a + ", " + b).orElseThrow();
        String selectSql = sourceSelectSql(table, copyColumns, columnSql);
        String existingSql = "SELECT " + columnSql + " FROM " + quote(table) + " WHERE " + quote("id") + " = ?";
        String placeholders = String.join(", ", copyColumns.stream().map(c -> "?").toList());
        String insertSql = "INSERT INTO " + quote(table) + " (" + columnSql + ") VALUES (" + placeholders + ")";

        int sourceRows = 0;
        int inserted = 0;
        int alreadyPresent = 0;
        try (Statement sourceStatement = source.createStatement();
             ResultSet rows = sourceStatement.executeQuery(selectSql);
             PreparedStatement existing = target.prepareStatement(existingSql);
             PreparedStatement insert = target.prepareStatement(insertSql)) {
            while (rows.next()) {
                sourceRows++;
                Object id = rows.getObject("id");
                existing.setObject(1, id);
                try (ResultSet current = existing.executeQuery()) {
                    if (current.next()) {
                        if (!sameRow(rows, current, copyColumns)) {
                            throw new SQLException("Target conflict in " + table + " for id=" + id
                                    + "; no rows were committed. Reconcile this record before retrying.");
                        }
                        alreadyPresent++;
                        continue;
                    }
                }
                ensureNoCaseInsensitiveConflict(target, table, rows, id);
                for (int i = 0; i < copyColumns.size(); i++) {
                    insert.setObject(i + 1, rows.getObject(copyColumns.get(i)));
                }
                try {
                    insert.executeUpdate();
                    inserted++;
                } catch (SQLException ex) {
                    throw new SQLException("Could not insert " + table + " id=" + id
                            + "; likely a conflicting unique key or missing FK. No rows were committed.", ex);
                }
            }
        }
        return new TableSummary(sourceRows, inserted, alreadyPresent);
    }

    private static String sourceSelectSql(String table, List<String> columns, String columnSql) {
        if (!"categories".equals(table)) {
            return "SELECT " + columnSql + " FROM " + quote(table) + " ORDER BY " + quote("id");
        }
        String selected = columns.stream().map(column -> "c." + quote(column)).reduce((a, b) -> a + ", " + b).orElseThrow();
        return "WITH RECURSIVE category_tree(id, depth) AS ("
                + "SELECT id, 0 FROM categories WHERE parent_id IS NULL "
                + "UNION ALL SELECT child.id, parent.depth + 1 FROM categories child "
                + "JOIN category_tree parent ON child.parent_id = parent.id) "
                + "SELECT " + selected + " FROM categories c "
                + "LEFT JOIN category_tree tree ON tree.id = c.id "
                + "ORDER BY tree.depth NULLS LAST, c.id";
    }

    private static void ensureNoCaseInsensitiveConflict(
            Connection target, String table, ResultSet sourceRow, Object id
    ) throws SQLException {
        String column = switch (table) {
            case "users", "newsletter_subscribers" -> "email";
            case "products" -> "sku";
            default -> null;
        };
        if (column == null) return;
        String value = sourceRow.getString(column);
        if (value == null) return;
        String sql = "SELECT id FROM " + quote(table) + " WHERE LOWER(" + quote(column) + ") = LOWER(?)";
        try (PreparedStatement statement = target.prepareStatement(sql)) {
            statement.setString(1, value);
            try (ResultSet matches = statement.executeQuery()) {
                if (matches.next() && !Objects.equals(String.valueOf(id), String.valueOf(matches.getObject(1)))) {
                    throw new SQLException("Case-insensitive " + column + " conflict in " + table
                            + " for source id=" + id + "; no rows were committed.");
                }
            }
        }
    }

    private static boolean sameRow(ResultSet source, ResultSet target, List<String> columns) throws SQLException {
        for (String column : columns) {
            if (!valuesEqual(source.getObject(column), target.getObject(column))) {
                return false;
            }
        }
        return true;
    }

    private static boolean valuesEqual(Object left, Object right) {
        if (left == null || right == null) return left == right;
        if (left instanceof Number leftNumber && right instanceof Number rightNumber) {
            return new BigDecimal(leftNumber.toString()).compareTo(new BigDecimal(rightNumber.toString())) == 0;
        }
        if (left instanceof Timestamp leftTimestamp && right instanceof Timestamp rightTimestamp) {
            return leftTimestamp.compareTo(rightTimestamp) == 0;
        }
        if (left instanceof java.util.Date leftDate && right instanceof java.util.Date rightDate) {
            return leftDate.getTime() == rightDate.getTime();
        }
        if (left instanceof Instant leftInstant && right instanceof Timestamp rightTimestamp) {
            return leftInstant.equals(rightTimestamp.toInstant());
        }
        if (left instanceof Timestamp leftTimestamp && right instanceof Instant rightInstant) {
            return leftTimestamp.toInstant().equals(rightInstant);
        }
        return Objects.equals(left, right);
    }

    private static List<String> columns(Connection connection, String table) throws SQLException {
        List<String> names = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT * FROM " + quote(table) + " WHERE 1 = 0")) {
            ResultSetMetaData metadata = result.getMetaData();
            for (int i = 1; i <= metadata.getColumnCount(); i++) {
                names.add(metadata.getColumnLabel(i).toLowerCase(Locale.ROOT));
            }
        }
        return names;
    }

    private static int countRows(Connection connection, String table) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM " + quote(table))) {
            result.next();
            return result.getInt(1);
        }
    }

    private static void requireSourceTables(Connection source) throws SQLException {
        for (String table : TABLE_ORDER) {
            columns(source, table);
        }
        columns(source, SESSION_TABLE);
    }

    private static void requireFlywaySchema(Connection target) throws SQLException {
        try (Statement statement = target.createStatement();
             ResultSet result = statement.executeQuery(
                     "SELECT version FROM flyway_schema_history WHERE success = TRUE ORDER BY installed_rank DESC LIMIT 1")) {
            if (!result.next() || !"4".equals(result.getString(1))) {
                throw new SQLException("Target schema must be initialized through PostgreSQL Flyway migration V4 before import.");
            }
        } catch (SQLException ex) {
            if (ex.getMessage() != null && ex.getMessage().contains("Target schema must")) throw ex;
            throw new SQLException("Target Flyway schema history is unavailable; start the production app once to apply V1-V4 first.", ex);
        }
    }

    private static void resetPostgresSequences(Connection connection) throws SQLException {
        for (String table : TABLE_ORDER) {
            String sql = "SELECT setval(pg_get_serial_sequence('" + table + "', 'id'), "
                    + "GREATEST(COALESCE(MAX(id), 1), 1), COUNT(*) > 0) FROM " + quote(table);
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }
    }

    private static String stripH2Extension(String path) {
        return path.endsWith(".mv.db") ? path.substring(0, path.length() - ".mv.db".length()) : path;
    }

    private static String firstNonBlank(String... values) {
        return Arrays.stream(values).filter(value -> value != null && !value.isBlank()).findFirst().orElse(null);
    }

    private static String quote(String identifier) {
        requireIdentifier(identifier);
        return '"' + identifier + '"';
    }

    private static void requireIdentifier(String identifier) {
        if (identifier == null || !identifier.matches("[a-z][a-z0-9_]*")) {
            throw new IllegalArgumentException("Unsafe SQL identifier: " + identifier);
        }
    }
}
