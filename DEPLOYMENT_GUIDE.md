# ShopSphere deployment (Render + Neon + Vercel)

## Backend: Render service with Neon PostgreSQL

1. Create a Neon PostgreSQL database. Copy its pooled connection URL if available; require SSL with `sslmode=require`.
2. Deploy `E_Commerce_Backend/render.yaml` as a Render Blueprint. It deploys only the API service; it does not create a Render database.
3. Add the following values to Render's backend environment. Keep credentials in the dashboard, not in source control.
   - `SPRING_PROFILES_ACTIVE=prod`
   - `DB_URL=<Neon PostgreSQL connection URL>`
   - `DB_USERNAME=<Neon role>`
   - `DB_PASSWORD=<Neon role password>`
   - `DB_TLS=true`
   - `DB_POOL_MAX_SIZE=5`, `DB_POOL_MIN_IDLE=1`, `DB_POOL_CONNECTION_TIMEOUT_MS=30000`
   - `FRONTEND_URL`, `JWT_SECRET`, and the desired SuperAdmin/payment/ImageKit secrets
4. Deploy once. Flyway initializes or upgrades the PostgreSQL schema. Hibernate uses `ddl-auto=validate`, so an incompatible schema fails startup rather than being silently altered.
5. Confirm `/actuator/health` is `UP` and review the logs for Flyway validation and PostgreSQL connectivity.

## Import local H2 records

Use [RENDER_DATABASE_SETUP.md](RENDER_DATABASE_SETUP.md) for the full additive migration procedure. In brief: stop the local backend, create an H2 backup, set Neon credentials in a local PowerShell session, run the migrator without `--apply`, review counts/conflicts, then run with `--apply`. It preserves IDs, BCrypt hashes and relational rows, imports the durable commerce tables, skips refresh-token sessions, and aborts on conflicting existing data.

Run the read-only SQL count/join checks in that guide after importing. The local H2 data currently has 6 users, 7 categories, 13 products, 3 carts, 2 coupons, and 13 inventory logs; it has no orders yet. Those counts may change as the local application is used, so use the migrator's report rather than treating this snapshot as authoritative. Local automated coverage and its PostgreSQL integration limits are recorded in [API_MIGRATION_TEST_REPORT.md](API_MIGRATION_TEST_REPORT.md).

Product image URL values migrate, but files behind local `/uploads/` URLs do not. Upload those files to ImageKit or another durable image service and update the URLs before production use.

## Frontend: Vercel

1. Deploy `F_Commers_Side` to Vercel.
2. Set `VITE_API_URL` to the Render API origin, without an `/api/v1` suffix, then redeploy.
3. Set the exact Vercel origin in the backend's `FRONTEND_URL` environment variable.
4. Check login, registration, catalog, cart, checkout/orders, and admin routes against the deployed API.
