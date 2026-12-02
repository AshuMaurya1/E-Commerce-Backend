# H2 to PostgreSQL Data Migration Report

## 1. Source H2 Database Inspection

Two file-based H2 databases were discovered in the workspace (neither was in-memory):

1. **Primary Backend H2 Database** (`E_Commerce_Backend/backend/data/shopsphere_dev.mv.db`, configured in `application-dev.yml` as `jdbc:h2:file:./data/shopsphere_dev;MODE=MySQL;DATABASE_TO_LOWER=TRUE;AUTO_SERVER=TRUE`):
   - `users`: **4 records**
     - `id=1`: `Ashu Singh Admin` (`ashuakgec2316@gmail.com`), role `ADMIN`, `active=TRUE`
     - `id=33`: `Test User` (`your-real-email@example.com`), role `CUSTOMER`, `active=TRUE`
     - `id=97`: `Ashu Maurya` (`ashukumar2597@gmail.com`), role `CUSTOMER`, `active=TRUE`
     - `id=98`: `Ashu Singh` (`ashusinghgolu2597@gmail.com`), role `CUSTOMER`, `active=TRUE`
   - `categories`: **2 records**
   - `products`: **1 record**
   - `product_images`: **1 record**
   - `carts`: **2 records**
   - `inventory_logs`: **1 record**
   - `refresh_tokens`: **23 records** (ephemeral sessions; not migrated so users re-authenticate cleanly on production)
   - `addresses`, `orders`, `order_items`, `payments`, `reviews`, `wishlist_items`, `coupons`: **0 records**

2. **Secondary Root H2 Database** (`E_Commerce_Backend/data/shopsphere_dev.mv.db`):
   - `users`: **1 record** (`id=1`, `ashukumar2597@gmail.com`) — duplicate email of `id=97` in the primary backend H2 database.

## 2. Backups Created

Before any code or schema changes, full binary backups and SQL exports were created in `E_Commerce_Backend/backups/h2_20261202/`:
- `backend_data_shopsphere_dev.mv.db`
- `root_data_shopsphere_dev.mv.db`
- `backend_data_dump.sql`
- `root_data_dump.sql`

Original H2 files in `backend/data/` and `data/` were **not** modified or deleted.

## 3. Migration Tool & Guarantees

Implemented in `com.shopsphere.migration.H2ToPostgresMigrator`:
- **Transactional**: Runs inside a single JDBC transaction on the target PostgreSQL database (`rollback` on any failure).
- **Idempotent**: Checks existing `id` and `LOWER(email)` values in target before inserting; duplicate emails are skipped safely without overwriting.
- **Password Hash Preservation**: Copies existing BCrypt `$2a$12$...` hashes verbatim without rehashing.
- **Role & Status Mapping**: Preserves `CUSTOMER` and `ADMIN` roles, sets `status` (`ACTIVE` / `INACTIVE`) from `active`, and initializes `token_version = 0`.
- **Sequence Sync**: Resets PostgreSQL `IDENTITY` sequences (`pg_get_serial_sequence`) after import so future inserts never collide with migrated IDs.

## 4. Running the Live Import to Render PostgreSQL

Once Render PostgreSQL (`shopsphere_db`) is provisioned and `shopsphere-backend` has run Flyway migrations (`V1`–`V4`) on startup:

```powershell
# From E_Commerce_Backend/backend (using External Database URL from Render Dashboard)
$env:DATABASE_URL="postgres://<user>:<password>@<external-host>:5432/shopsphere_db"
.\mvnw.cmd -q compile exec:java -Dexec.mainClass="com.shopsphere.migration.H2ToPostgresMigrator" -Dexec.args="./data/shopsphere_dev"
```

## 5. Status

- **H2 Backup**: Completed (`4` primary users + catalog/cart records backed up).
- **Automated Migration Verification**: Verified via `DataSourceAndMigrationTest` (ID preservation, BCrypt hash preservation, duplicate email skipping, idempotent re-run).
- **Live Render PostgreSQL Import**: Pending Render dashboard login and PostgreSQL provisioning.
