# API and migration test report

## Automated verification

Command (from `backend/`): `.\mvnw.cmd test`

Result: **38 tests passed; 0 failures, 0 errors, 0 skipped**.

The suite ran using the test profile and H2. It covers Spring context/startup, registration and authentication, addresses, product/category listing, carts/coupons, checkout and order/payment flows, inventory operations, reviews/admin actions, SuperAdmin/RBAC, and payment simulation safeguards.

The database migration tests additionally verify:

- Neon PostgreSQL URL parsing, credentials, and required TLS handling.
- PostgreSQL Flyway V1/V3/V4 scripts and representative data imports against H2 PostgreSQL compatibility mode.
- Dry-run rollback, durable table coverage, preserved user IDs and BCrypt hashes, repeat-import idempotence, refresh-token exclusion, and conflict rollback without overwriting target rows.

## Not verified against a live deployment

No Neon database URL or credentials are configured in this workspace, and no local PostgreSQL server was available. The 38 passing tests are not a live Neon or public Render API test. Native PostgreSQL query behavior and deployed login/catalog/cart/checkout/admin flows still need to be checked after the Neon environment variables are set and the H2 import is reviewed.

Use the read-only count and product/category join queries in [RENDER_DATABASE_SETUP.md](RENDER_DATABASE_SETUP.md) for post-import verification.
