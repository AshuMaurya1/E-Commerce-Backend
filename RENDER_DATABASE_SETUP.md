# Neon PostgreSQL for the Render backend

Render continues to host the Spring Boot service. Production data lives in Neon PostgreSQL; local development continues to use the file-based H2 database.

## Configure Neon and Render

1. Create a Neon project and database. Copy the pooled or direct PostgreSQL connection details from the Neon dashboard. Use a pooled connection string for the Render service when available.
2. In the Render `shopsphere-backend` environment, set:

   | Variable | Value |
   |---|---|
   | `SPRING_PROFILES_ACTIVE` | `prod` |
   | `DB_URL` | Neon connection URL, with `sslmode=require` |
   | `DB_USERNAME` | Neon role/user name, unless included in `DB_URL` |
   | `DB_PASSWORD` | Neon role password, unless included in `DB_URL` |
   | `DB_TLS` | `true` |
   | `DB_POOL_MAX_SIZE` | `5` |
   | `DB_POOL_MIN_IDLE` | `1` |
   | `DB_POOL_CONNECTION_TIMEOUT_MS` | `30000` |

   Keep these values in Render's secret environment settings. Do not commit them. The Blueprint marks database credentials as manual values and no longer provisions Render PostgreSQL.
3. Deploy once. Flyway applies PostgreSQL migrations V1, V3, and V4. Hibernate runs in `validate` mode; it does not change the schema or import records.
4. Check `GET /actuator/health`. Confirm the Render logs show a PostgreSQL connection and successful Flyway migration before importing H2 data.

## Back up and migrate local H2 data

The migrator is additive, transactional, and repeatable. It copies matching row IDs and values into existing Flyway tables. It never updates or deletes Neon rows. Identical rows already present are skipped; an ID with different values or any unique-key/FK conflict aborts the transaction for manual reconciliation.

1. Stop the local backend so H2 can be opened read-only, then make a backup:

   ```powershell
   cd E_Commerce_Backend/backend
   .\backup-database.ps1
   ```

2. Set the Neon connection values in the local PowerShell session (do not put credentials on the command line or in a committed file):

   ```powershell
   $env:DB_URL = 'jdbc:postgresql://<neon-host>/<database>?sslmode=require'
   $env:DB_USERNAME = '<neon-role>'
   $env:DB_PASSWORD = '<neon-password>'
   ```

3. Run a dry-run first. It checks the source and target constraints inside a transaction and rolls back all inserts:

   ```powershell
   .\mvnw.cmd -DskipTests compile org.codehaus.mojo:exec-maven-plugin:3.5.0:java `
     '-Dexec.mainClass=com.shopsphere.migration.H2ToPostgresMigrator' `
     '-Dexec.args=./data/shopsphere_dev --dry-run'
   ```

4. Review the per-table counts. After verifying the Neon backup and target, repeat the command with `--apply` instead of `--dry-run`.
5. Run the verification queries below and then exercise login, product listing, cart, checkout/order history, and admin workflows against the production service.

The migrator includes users (preserving IDs and BCrypt hashes), categories, products, image metadata/URLs, addresses, carts/items, coupons, orders/items, payments, reviews, wishlist items, inventory logs, order status history, audit logs, and newsletter subscriptions. Refresh-token sessions are intentionally excluded because the production JWT secret differs; customers will sign in again after migration.

Product image URL strings are copied. Files referenced by local `/uploads/...` paths are not copied to Neon; upload those images to ImageKit or another durable image host and update the product image URLs before relying on them in production.

## Verify target data

Run these read-only queries in Neon SQL Editor after the import:

```sql
SELECT 'users' AS table_name, COUNT(*) AS rows FROM users
UNION ALL SELECT 'categories', COUNT(*) FROM categories
UNION ALL SELECT 'products', COUNT(*) FROM products
UNION ALL SELECT 'product_images', COUNT(*) FROM product_images
UNION ALL SELECT 'carts', COUNT(*) FROM carts
UNION ALL SELECT 'cart_items', COUNT(*) FROM cart_items
UNION ALL SELECT 'addresses', COUNT(*) FROM addresses
UNION ALL SELECT 'orders', COUNT(*) FROM orders
UNION ALL SELECT 'order_items', COUNT(*) FROM order_items
UNION ALL SELECT 'payments', COUNT(*) FROM payments
UNION ALL SELECT 'reviews', COUNT(*) FROM reviews
UNION ALL SELECT 'wishlist_items', COUNT(*) FROM wishlist_items
UNION ALL SELECT 'coupons', COUNT(*) FROM coupons
UNION ALL SELECT 'inventory_logs', COUNT(*) FROM inventory_logs
UNION ALL SELECT 'order_status_history', COUNT(*) FROM order_status_history
UNION ALL SELECT 'audit_logs', COUNT(*) FROM audit_logs
UNION ALL SELECT 'newsletter_subscribers', COUNT(*) FROM newsletter_subscribers
ORDER BY table_name;
```

Then check product details and foreign-key joins:

```sql
SELECT p.id, p.name, p.sku, p.price, p.stock_quantity, c.name AS category,
       pi.image_url
FROM products p
JOIN categories c ON c.id = p.category_id
LEFT JOIN product_images pi ON pi.product_id = p.id AND pi.is_primary
ORDER BY p.id;
```
