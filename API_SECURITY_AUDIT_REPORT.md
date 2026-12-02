# API Security Audit Report

Audit date: 2026-12-02

## Scope and verification limits

This audit inspected the checked-out Spring Boot source under `backend/src/main` and attempted the backend Maven test suite. The deployed Render service and its production database were not accessible from this execution environment, so no live login, registration, refresh-cookie, endpoint-status, or production category-table checks are claimed.

## Endpoint access rules

| Endpoint group | Access | Source rule / controller behavior |
| --- | --- | --- |
| `POST /api/v1/auth/register`, `/login`, `/refresh`, `/logout`, `/reset-password` | Public at filter-chain level | `/api/v1/auth/**` is `permitAll`; refresh uses the HttpOnly `shopsphere_refresh_token` cookie. Logout accepts a missing token and revokes it if supplied. |
| `GET /api/v1/products/**` | Public | Explicit GET matcher; list, detail, related products. |
| `GET /api/v1/categories/**` | Public | Explicit GET matcher; list and slug lookup. |
| `GET /api/v1/reviews/product/**` | Public | Explicit matcher. Review writes are authenticated; moderation routes are admin-only. |
| `POST /api/v1/newsletter/subscribe` | Public | Explicit matcher. |
| `POST /api/v1/payments/webhook` | Public to Spring Security | Webhook controller/service performs its own signature validation; this was not live-tested in this audit. |
| `GET /uploads/**` | Public | Explicit matcher for public uploaded assets. |
| Swagger/OpenAPI and `/actuator/health` | Public | Explicit matchers. |
| `/api/v1/admin/**` | `ADMIN` or `SUPERADMIN` | `hasAnyRole("ADMIN", "SUPERADMIN")`; Spring role prefix means `ROLE_ADMIN` / `ROLE_SUPERADMIN`. Includes admin category creation and administration. |
| `/api/v1/superadmin/**` | `SUPERADMIN` only | Explicit `hasRole("SUPERADMIN")`; controller also has `@PreAuthorize("hasRole('SUPERADMIN')")`. |
| All other routes | Authenticated | `.anyRequest().authenticated()`. Includes cart, wishlist, orders, user profile, addresses, payment operations, review writes, and admin-related routes outside public matchers. |

## Authorization and authentication findings

- Public product and category browsing is enabled in source. The category list returning `{ "data": [] }` is a successful empty result, not an authorization error.
- Cart, wishlist, orders, profile, addresses, and other non-public routes require authentication. Admin endpoints require `ADMIN` or `SUPERADMIN`; superadmin management requires `SUPERADMIN`.
- The configured authentication entry point returns HTTP 401 with `{"success":false,"message":"Authentication required"}`. The access-denied handler returns HTTP 403 with `{"success":false,"message":"Access denied"}`.
- JWT parsing remains enabled. The filter checks token signature/claims through `JwtService`, account enabled/locked state, and token version; invalid JWTs clear the security context and do not grant access.
- Login and registration are mapped to `POST /api/v1/auth/login` and `POST /api/v1/auth/register`. Both set an HttpOnly refresh cookie and return access-token data. Source inspection confirms these mappings, but deployed API success was not tested.
- Refresh reads the `shopsphere_refresh_token` cookie. With no cookie it returns 204; with a token it rotates through `AuthService.refresh` and resets the cookie. Cookie settings are controlled by `COOKIE_SECURE` and `COOKIE_SAME_SITE`, path `/api/v1/auth`. Production behavior and browser acceptance were not verified live.
- Category creation is already available at `POST /api/v1/admin/categories`, protected by the `/api/v1/admin/**` rule. An authorized ADMIN or SUPERADMIN can create a category; no fake category data was added.

## Category database state

The deployed API's empty category list establishes that it returned no active categories for that query at the time reported. It does not establish whether inactive rows exist or whether the production category table is empty. This audit had no production database connection and did not query or mutate the database. Local source configuration opts out of sample catalog seeding by default (`APP_SEED_SAMPLE_DATA=false`).

To create a real category, authenticate as an authorized ADMIN/SUPERADMIN and call `POST /api/v1/admin/categories` with a valid `CategoryRequest`. Do not use an unauthenticated request or insert placeholder records. The exact DTO fields should be confirmed against `backend/src/main/java/com/shopsphere/category/dto/CategoryDtos.java` before issuing the request.

## Files changed

- `API_SECURITY_AUDIT_REPORT.md` — added this audit report.
- No Spring Boot source or security configuration was changed; inspected rules already implement the requested public/private access split and role boundaries.

## Test results

- `backend/mvnw.cmd test` — **not run to completion**. Maven failed before test execution with `Could not create local repository at C:\.m2\repository` (`LocalRepositoryNotAccessibleException`).
- Retried with `-Dmaven.repo.local=C:\Users\Administrator\.m2\repository` — same failure; the wrapper still selected `C:\.m2\repository`.
- Existing Surefire report files were present in `backend/target/surefire-reports`, but they predate this audit and were not counted as results of this test run.
- No claims are made that deployed login, registration, refresh, 401/403 responses, category creation, or production database contents were tested.

## Follow-up required for a full deployed QA pass

Run the test suite in an environment with a writable Maven local repository. Then exercise the deployed auth flows and role matrix using dedicated test accounts, and query production category counts using read-only database credentials. Keep credentials and refresh-cookie values out of the report.
