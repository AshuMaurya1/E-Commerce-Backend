# ShopSphere Backend

Render hosts the Spring Boot API. The `dev` profile stores local data in file-based H2; the `prod` profile connects to Neon PostgreSQL. Flyway owns production schema changes and Hibernate validates the schema at startup.

## Local development

From `backend/`:

```powershell
.\mvnw.cmd spring-boot:run
```

The default profile is `dev`, using `./data/shopsphere_dev.mv.db`. Demo catalog seeding is enabled for local development and can be disabled with `APP_SEED_SAMPLE_DATA=false`.

## Production deployment

1. Create the Neon project/database and keep its connection credentials private.
2. Deploy this repository to Render from `render.yaml`.
3. Set `DB_URL`, `DB_USERNAME`, and `DB_PASSWORD` in the Render service environment. Use Neon’s PostgreSQL connection URL with `sslmode=require`; a pooled URL is preferred for the web service.
4. Set `SPRING_PROFILES_ACTIVE=prod`, `DB_TLS=true`, and the existing app secrets such as `JWT_SECRET`, `FRONTEND_URL`, and payment/image provider keys.
5. Deploy and confirm Flyway applies PostgreSQL V1, V3, and V4, Hibernate validation succeeds, and `/actuator/health` reports `UP`.
6. Back up local H2, run the migrator in dry-run mode, review its report, then rerun with `--apply`. Full steps and verification queries are in [RENDER_DATABASE_SETUP.md](RENDER_DATABASE_SETUP.md).

Never rely on Hibernate `ddl-auto=update` to move data. Schema migrations and data imports are separate operations. Do not commit `.env`, local database files, or backups.
