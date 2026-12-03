# Database persistence and backups

## Local development

The development profile stores the live database at `backend/data/shopsphere_dev.mv.db`. It is file based, so restarting the backend does not clear its records. Keep this file when moving or reinstalling the project.

Create a consistent backup while the backend is running from PowerShell:

```powershell
cd E_Commerce_Backend/backend
.\backup-database.ps1
```

The script writes a timestamped H2 backup under `E_Commerce_Backend/backups/`. That folder is ignored by Git; copy backups to a separate drive or cloud backup location to protect against loss of this computer or workspace.

## Production

Production uses the PostgreSQL database configured through `DATABASE_URL`; it does not save production records in the container filesystem. The current Render Blueprint requests the Free PostgreSQL plan, which expires after 30 days. For continuing production storage, provision a paid PostgreSQL plan in Render and keep its database attached to the service. No paid plan can be selected here without access to the Render account and authorization for its recurring cost.

Before importing or replacing a production database, take a provider backup and verify the target database. The local H2 backup is a recovery copy of local development data and is not automatically imported into production.
