# ShopSphere Production Deployment Guide (Render + Vercel)

## 1. Backend Deployment (Render)

1. Push the updated `E_Commerce_Backend` repository to GitHub (`.env`, `backend/data/`, and `backups/` are gitignored; verify no secrets are staged).
2. Log in to [Render Dashboard](https://dashboard.render.com/) and create a **Blueprint** from your GitHub repository (using `E_Commerce_Backend/render.yaml`).
3. Set the required secret environment variables in Render:
   - `FRONTEND_URL`: e.g. `https://e-commerce-side-three.vercel.app`
   - `SUPERADMIN_EMAIL`: your initial SuperAdmin email
   - `SUPERADMIN_PASSWORD`: strong initial password (8+ chars, upper/lower/digit)
   - `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET` (if live payments enabled)
   - `IMAGEKIT_PUBLIC_KEY`, `IMAGEKIT_PRIVATE_KEY`, `IMAGEKIT_URL_ENDPOINT`
4. On first boot with `SPRING_PROFILES_ACTIVE=prod`:
   - `DataSourceConfig` connects to Render PostgreSQL via `DATABASE_URL` with `sslmode=require`.
   - Flyway executes `classpath:db/migration/postgresql` (`V1`, `V3`, `V4`).
   - Hibernate validates schema (`ddl-auto: validate`).
   - `SuperAdminBootstrap` creates the initial `SUPERADMIN` account once.
   - Health check passes at `GET /actuator/health`.

## 2. Migrating Existing H2 Data

After the backend has initialized the PostgreSQL schema on Render, run `H2ToPostgresMigrator` locally using the **External Database URL** from Render Dashboard (see `DATA_MIGRATION_REPORT.md`).

## 3. Frontend Deployment (Vercel)

1. Push `F_Commers_Side` to GitHub (or deploy via Vercel CLI).
2. Ensure `VITE_API_URL` points to `https://<your-render-service>.onrender.com` (for example `https://e-commerce-backend-b3qf.onrender.com`) in Vercel Environment Variables, then trigger a redeploy.
3. Verify routes:
   - `/` & `/register` → Public Customer storefront & signup (always `CUSTOMER`)
   - `/login` → Role-aware redirect (`SUPERADMIN` → `/superadmin`, `ADMIN` → `/admin`, `CUSTOMER` → `/`)
   - `/admin/**` → `ADMIN` and `SUPERADMIN`
   - `/superadmin/**` → `SUPERADMIN` only
