# H2 to Neon PostgreSQL migration report

## Source snapshot

Source: `backend/data/shopsphere_dev.mv.db`, profile `dev`, Flyway schema version 4. A fresh consistent H2 backup is at `backups/shopsphere_20261204_004356.zip`.

| Table | Rows |
|---|---:|
| users | 6 |
| categories | 7 |
| products | 13 |
| product_images | 19 |
| carts | 3 |
| cart_items | 0 |
| addresses | 0 |
| coupons | 2 |
| orders | 0 |
| order_items | 0 |
| payments | 0 |
| reviews | 0 |
| wishlist_items | 0 |
| inventory_logs | 13 |
| order_status_history | 0 |
| audit_logs | 0 |
| newsletter_subscribers | 0 |
| refresh_tokens | 51 |

The 13 products currently comprise the original product and the 12 local sample catalog entries. The migrator copies image URL metadata; it does not upload local `/uploads/` files.

## Migration behavior

`com.shopsphere.migration.H2ToPostgresMigrator` is additive and transactional. It imports all 17 durable application tables in foreign-key order, preserving IDs, row values, BCrypt hashes, relationships, inventory, and image URL strings. It skips refresh-token sessions so users sign in again after cutover.

Without `--apply`, rows are inserted inside a target transaction and rolled back after constraint validation. With `--apply`, the transaction commits and PostgreSQL identity sequences are advanced. Repeated imports skip rows that match by ID and value. A different row using an existing ID, case-insensitive email/SKU collision, or other unique/FK conflict aborts and rolls back; existing target data is never updated or deleted. Manual conflict resolution may be needed before retrying.

The target must first have Flyway migrations V1, V3, and V4 applied. Hibernate runs with `ddl-auto=validate`; it does not transfer data or mutate production schema. The Render Blueprint now asks for Neon URL/user/password as secret environment values and no longer creates Render PostgreSQL.

## Local verification

- `mvnw.cmd test`: **38 tests passed, 0 failures/errors**.
- Migration tests cover dry-run rollback, all durable table groups, idempotent re-run, conflicting ID and case-insensitive email rollback, source/target BCrypt hash equality, and Neon URL parsing/TLS settings.
- PostgreSQL Flyway migrations plus representative imports also pass against H2 in PostgreSQL compatibility mode. This is a schema/import smoke test, not a live PostgreSQL integration test.
- Existing authentication, product, cart, checkout/order, inventory, review, and admin test classes pass in the H2 test profile.

## Not yet run against Neon

No Neon `DB_URL`, user, or password is configured in the workspace, and no PostgreSQL server is available locally. Therefore the live Neon schema, row counts, native PostgreSQL repository queries, authentication, and checkout have not been verified. The local dry-run/apply commands and read-only SQL verification queries are in [RENDER_DATABASE_SETUP.md](RENDER_DATABASE_SETUP.md). Do not report migration complete until those commands are run against the intended Neon project and its counts are reviewed.

Local uploaded image bytes also need transfer to ImageKit or another durable image host; copying `/uploads/...` strings alone does not move the files.
