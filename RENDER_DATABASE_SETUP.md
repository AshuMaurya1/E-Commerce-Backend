# Render Permanent PostgreSQL Database Setup

## Overview

ShopSphere production (`SPRING_PROFILES_ACTIVE=prod`) is configured to run on **Render Managed PostgreSQL** (`shopsphere_db`) using `com.shopsphere.config.DataSourceConfig` and Flyway migrations in `classpath:db/migration/postgresql`.

## 1. Provisioning on Render

1. Sign in to the [Render Dashboard](https://dashboard.render.com/) using your authorized GitHub/Render session.
2. Either deploy via Blueprint (`E_Commerce_Backend/render.yaml`), which defines:
   - PostgreSQL database service: `shopsphere-db` (`databaseName: shopsphere_db`, `user: shopsphere_user`)
   - Web service: `shopsphere-backend` (Docker runtime, health check `/actuator/health`)
3. Or create the PostgreSQL database manually in Render:
   - **Name**: `shopsphere-db`
   - **Database**: `shopsphere_db`
   - **User**: `shopsphere_user`
   - **Region**: Same region as `shopsphere-backend` (for internal private networking)
   - **Plan**: Choose a paid plan (e.g. Starter/Basic) for permanent non-expiring storage; Render Free PostgreSQL databases expire after 30 days.

## 2. Environment Variables for `shopsphere-backend`

Configure these in **Render Dashboard → shopsphere-backend → Environment**:

| Variable | Value / Source | Notes |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `prod` | Activates `application-prod.yml` and `DataSourceConfig` |
| `DATABASE_URL` | **Internal Database URL** from `shopsphere-db` | Automatically linked via `render.yaml` `fromDatabase` |
| `DB_TLS` | `true` | Appends `sslmode=require` if not present in `DATABASE_URL` |
| `JWT_SECRET` | Auto-generated (32+ chars) | Required by `JwtService` |
| `FRONTEND_URL` | Your Vercel frontend URL | Used for CORS and origin validation |
| `COOKIE_SECURE` | `true` | Required for HTTPS cookies |
| `COOKIE_SAME_SITE` | `None` | Required for cross-site Vercel ↔ Render refresh cookies |
| `SUPERADMIN_EMAIL` | Your initial SuperAdmin email | Used once if no `SUPERADMIN` exists |
| `SUPERADMIN_PASSWORD` | Strong initial password | Never committed to Git or logged |

## 3. Connection String Formats Supported

`DataSourceConfig.resolveConfig(...)` supports:
- Render Internal/External URLs: `postgres://user:password@host:port/shopsphere_db` or `postgresql://...`
- Standard JDBC URLs: `jdbc:postgresql://host:port/shopsphere_db` (with optional `DB_USERNAME` / `DB_PASSWORD`)
- Discrete variables: `DB_HOST`, `DB_PORT` (default `5432`), `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`

> **External vs Internal Connection**:
> - Use Render's **Internal Database URL** for `shopsphere-backend` running on Render (low latency, private network).
> - Use Render's **External Database URL** only from your local machine when running `H2ToPostgresMigrator` to import existing H2 data.
