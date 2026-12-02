# Three-Role RBAC & Security Implementation (`CUSTOMER` / `ADMIN` / `SUPERADMIN`)

## 1. Roles & Permissions

| Role | Public Signup | Access Scope | Admin Creation |
|---|---|---|---|
| `CUSTOMER` | Yes (`/api/v1/auth/register`) | Storefront, cart, wishlist, addresses, orders, own profile | No (`403 Forbidden`) |
| `ADMIN` | No | `/api/v1/admin/**` (products, categories, inventory, orders, customers, coupons, reviews, analytics) | No (`403 Forbidden`) |
| `SUPERADMIN` | No (Env Bootstrap Only) | `/api/v1/superadmin/**` + `/api/v1/admin/**` | Yes (`POST /api/v1/superadmin/admins`) |

- Public registration (`AuthService.register`) always assigns `Role.CUSTOMER` and `AccountStatus.ACTIVE` regardless of any extra fields in the request body.
- `AdminDashboardService.setCustomerActive` rejects attempts to modify non-`CUSTOMER` accounts (`ADMIN` or `SUPERADMIN`).

## 2. Secure SuperAdmin Bootstrap

Implemented in `com.shopsphere.config.SuperAdminBootstrap`:
- Runs at startup (`@Order(0)`).
- Reads `SUPERADMIN_EMAIL`, `SUPERADMIN_PASSWORD`, and `SUPERADMIN_FULL_NAME` from environment variables.
- Checks `userRepository.countByRole(Role.SUPERADMIN) > 0` first — if a SuperAdmin already exists, it exits immediately (idempotent, no duplicates, no overwrites).
- Never uses a hardcoded default password and never logs credentials.
- `AdminSeeder` is annotated with `@Profile("!prod")` so hardcoded dev/test admin accounts are never seeded in production.

## 3. Account Status & Immediate Session Invalidation

`AccountStatus` enum: `ACTIVE`, `SUSPENDED`, `INACTIVE`.
- `User` stores `status`, synchronized `active` boolean, and `token_version` (`BIGINT`).
- `JwtService` embeds `tv` (`tokenVersion`) in every access token.
- `JwtAuthenticationFilter` verifies `versionMatches && userDetails.isEnabled() && userDetails.isAccountNonLocked()` on every request.
- When `SuperAdminService` suspends (`SUSPENDED`), deactivates (`INACTIVE`), or resets the password of an `ADMIN`, it increments `tokenVersion` and revokes all refresh tokens — immediately invalidating both existing JWTs and refresh sessions.

## 4. SuperAdmin API Endpoints (`/api/v1/superadmin/**`)

Protected by `SecurityConfig` (`hasRole("SUPERADMIN")`) and `@PreAuthorize("hasRole('SUPERADMIN')")`:
- `POST /api/v1/superadmin/admins` — Create Admin (`Role.ADMIN` assigned server-side)
- `GET /api/v1/superadmin/admins` — List/search Admins
- `GET /api/v1/superadmin/admins/{id}` — Get Admin details
- `PATCH /api/v1/superadmin/admins/{id}/status` — Update Admin status (`ACTIVE`, `SUSPENDED`, `INACTIVE`)
- `PUT /api/v1/superadmin/admins/{id}/reset-password` — Reset Admin password and invalidate active sessions
- `GET /api/v1/superadmin/audit-logs` — Paginated security audit log viewer

## 5. Audit Logging

`AuditLog` (`audit_logs` table) records `actorUserId`, `actorEmail`, `actorRole`, `actionType`, `targetUserId`, `targetEmail`, `outcome`, `details`, and `createdAt` for `SUPERADMIN_BOOTSTRAPPED`, `ADMIN_CREATED`, `ADMIN_ACTIVATED`, `ADMIN_SUSPENDED`, `ADMIN_DEACTIVATED`, `ADMIN_PASSWORD_RESET`, and failed privileged operations. No passwords or tokens are ever stored.
