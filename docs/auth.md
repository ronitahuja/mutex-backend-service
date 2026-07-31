# Authentication Module

Last reviewed: 2026-07-31

## Product Roles

Mutex supports:

- `ADMIN`: isolated platform-admin authentication and APIs.
- `TENANT_ADMIN`: organization administration after tokenized onboarding.
- `RECRUITER`: password-authenticated assessment owner.
- `CANDIDATE`: limited identity issued only for an active recruiter invitation after project-specific email OTP.

`ONBOARDING` is a purpose-limited token authority, not a general product role. There is no learner account, self-service signup, or public password-login flow.

## Main Components

- `AuthController`: recruiter/tenant login, candidate OTP/login, `/me`.
- `AuthService`: credential verification, invitation checks, candidate start handling, sanitized profiles.
- `JwtService`: token issue/parse.
- `JwtAuthFilter`: converts Bearer JWT claims into the WebFlux security context.
- `TenantRequestResolver`: maps a trusted browser `Origin` (or same-origin
  request `Host`) such as `a.example.com` to the unique tenant settings row.
- `OtpService`: purpose-scoped Redis OTP storage and email delivery.
- `SecurityConfig`: route-to-role mapping.
- `AdminAuthController` and admin services: separate platform-admin flow.
- Tenant onboarding/profile logic: tenant controller/service domain.

## HTTP Contracts

### Recruiter

`POST /api/auth/login/recruiter`

This endpoint is available only through a configured tenant subdomain. It
validates active verified recruiter credentials, requires the host-resolved
tenant to match the account's persisted `tenantId`, resolves the recruiter's
active tenant, and returns `LoginResponse` plus a `RECRUITER` JWT. The response
includes the persisted `tenantId`; company name, logo key, and theme come from
the tenant record so every
recruiter in that tenant receives the same current branding. The tenant record
is the unique `tenant_settings` document whose `_id` equals the recruiter's
persisted `tenantId`.

### Tenant Admin

`POST /api/auth/login/tenant-admin`

Requires the configured tenant subdomain, validates the individual
tenant-admin account, matches that subdomain's tenant to the account, resolves the shared
`tenant_settings` document whose `_id` equals its persisted `tenantId`, and returns a
`TENANT_ADMIN` JWT with the tenant ID and current organization branding.
Password onboarding marks the first administrator's account verified, but the
tenant remains pending until that administrator's first successful login.
Later platform deactivation is authoritative and blocks login.

### Candidate OTP

`GET /api/auth/candidate-invitations/{invitationToken}`

The candidate entry page first performs this read-only preflight. It validates the invitation, fixed deadline, active project, completed positive indexing metadata, and at least one current-model `project_embeddings` document with non-empty content and `fileEmbedding`. It never creates or emails an OTP. The response also contains the owning tenant's current company name, public logo key, and allowlisted theme color, including when setup is incomplete. Incomplete index state is a normal successful API response with `{ ready: false, message: ... }`; invalid or expired invitations remain terminal errors. This expected readiness state does not use exception logging.

`POST /api/auth/candidate-invitations/{invitationToken}/otp`

The browser submits no candidate email or project. `AuthService` validates the 43-character base64url token, hashes it with SHA-256, resolves the active `ProjectAccess`, and derives normalized email/project from that row. Before generating an OTP, it requires an active project, valid duration, and—when already started—an unexpired deadline, then repeats authoritative live-index readiness. A matching same-invitation `ProjectSession.expiresAt` is the fixed authoritative deadline; `ProjectAccess.startedAt + Project.estimatedMinutes` is used only before such a session exists. Invalid, unknown, revoked, explicitly completed, or expired links return `410 Gone`, so no OTP is wasted and the mapping is not disclosed. Ordinary test Submit does not invalidate the invitation or candidate JWT because it leaves the attempt active.

Legacy project-ID links cannot safely identify one candidate when a project has multiple invitees. Unjoined access rows created before token hashes therefore appear to recruiters as `LINK_UPDATE_REQUIRED`; an explicit resend creates the new mapping and email. Access-list reads never send migration email.

The OTP Redis purpose contains the invitation-token hash, preventing a code from surviving link rotation. Email remains normalized for OTP storage and candidate JWT identity but is never a public candidate-auth parameter.

`POST /api/auth/candidate-invitations/{invitationToken}/verify?otp={otp}`

The service repeats token/access/project/deadline checks before consuming the OTP, marks access verified, and sets `startedAt` only when null. `CandidateLoginResponse` returns the candidate JWT, mapped project ID, resolved tenant ID, and current company/logo/theme fields required for the tenant-branded candidate workspace. Re-login does not reset the interview clock.

The returned candidate identity uses the verified email as subject/id and role
`CANDIDATE`; it does not persist a reusable candidate account. Candidate JWTs
also carry the resolved `tenantId`, `projectId`, and `projectAccessId`. Generic
unscoped candidate-token creation is rejected. On every request the filter
requires the subject to equal the email claim and resolves that exact active,
OTP-verified, started access row. Candidate controllers and WebSocket handlers
then bind the requested session to the same access ID, project, email, and
invitation start before applying active-status/deadline rules.

### Candidate lifecycle and authentication continuity

The candidate JWT lifetime and attempt lifetime are separate:

- Run and ordinary Submit preserve the existing authenticated candidate
  session and fixed deadline.
- Repeated Submit never requires another OTP.
- Refresh/create-resume returns the same invitation-scoped `ACTIVE` attempt.
- Finish Test persists `COMPLETED`; later candidate workspace operations and
  OTP entry are terminal even if the JWT itself has not expired.
- Timeout completion persists deadline `SUBMITTED` and is terminal.
- The scheduled offline fallback persists `EXPIRED`.

A future-deadline legacy `SUBMITTED` row from the former submit-ends-session
behavior is normalized to `ACTIVE` during candidate resume/workspace access.
This migration is bound to the same project, candidate, exact
`projectAccessId`, tenant, and invitation `startedAt`; it cannot cross into a
new invitation or reopen `COMPLETED`/elapsed work.

The public tenant-branded completion page is a frontend route and needs no
backend access token. Clearing candidate auth after Finish does not create a
backend redirect to recruiter or tenant login.

### Current Profile

- `GET /api/auth/me`: sanitized recruiter profile or invitation-scoped
  candidate identity. Candidate profiles include live tenant
  ID/company/logo/theme resolved from the authenticated scope, allowing an
  existing browser session to refresh stale presentation safely. Recruiter
  profiles include tenant-authoritative company name,
  company logo key, and theme.
- `GET /api/auth/session`: authenticated session-health check used by the
  browser on initial load, focus, and a bounded interval so authoritative
  tenant deactivation is observed even while a page is otherwise idle.
- `PUT /api/auth/me`: recruiter display-name update only.
- `GET/PUT /api/tenant-admin/me`: tenant profile flow.
- Platform admin profile/management uses admin-user endpoints.

## Authorization Rules

- `/api/auth/me` and `/api/auth/session` are authenticated exact matchers.
  `GET /me` is limited to recruiter/candidate, `PUT /me` is recruiter-only,
  and `/session` supports the four authenticated product roles.
- `/api/candidate/**` requires `CANDIDATE`.
- `/api/recruiter/**` requires `RECRUITER` except explicitly reviewed narrower recording transports.
- `/api/tenant-admin/**` requires `TENANT_ADMIN` except public onboarding.
- `/api/admin/**` requires `ADMIN` except admin login/bootstrap rules.
- Exact public logo reads and exact terminal/screen WebSocket handshakes are
  narrowly allowlisted. Swagger/OpenAPI requires `ADMIN`.
- Remaining unmatched routes are denied.

Role authorization is only the first layer. Candidate project/session operations also require session ownership, active OTP-verified access, matching invitation start, and an unexpired fixed deadline.

An active access row that is not yet OTP verified (or has no `startedAt`) returns HTTP `403` with stable code `CANDIDATE_VERIFICATION_REQUIRED`. Missing or revoked access remains a separate authorization response. The stable code lets the browser safely restart the correct invitation's OTP flow without parsing display text.

## Token and Secret Rules

- REST transport is `Authorization: Bearer <JWT>`.
- Tenant-admin, recruiter, candidate, invitation, and onboarding requests
  resolve tenant context from `Origin` first and same-origin `Host` second.
  Client-supplied tenant IDs and custom tenant headers are ignored. Account
  JWTs carry `tenantId`, and every request must match JWT → current account →
  resolved subdomain. Terminal and screen WebSocket handshakes apply the same
  origin/host comparison.
- `TENANT_ADMIN` and `RECRUITER` validation requires an active persisted
  account with matching role and `email_verified=true`, resolves the account's
  `tenantId`, and requires `tenant_settings.is_tenant_active`. This check runs
  for every Bearer request, so account or tenant deactivation invalidates
  otherwise unexpired account JWTs immediately.
- `CANDIDATE` validation requires invitation-scoped tenant/project/access
  claims, subject/email equality, the exact active OTP-verified started access
  row, and the same current tenant setting on every Bearer request.
  Invitation preflight, OTP send, and OTP verification also resolve the
  project owner's tenant before issuing a candidate token. Deactivation
  therefore blocks new invitations before an OTP is spent and invalidates an
  already-running candidate session.
- Tenant activity is enforced by composition through `TenantAccessService` and
  the central JWT/WebSocket entry points. Controllers and services must not
  inherit an authentication base class or rely on constructor side effects;
  reactive authorization must execute per subscription and cover transports
  that do not pass through controller inheritance.
- Inactive tenant failures use HTTP `403` and stable code
  `TENANT_INACTIVE` with safe contact-administrator copy.
- `RECRUITER`, `TENANT_ADMIN`, and `ADMIN` tokens use `JWT_ACCOUNT_EXPIRATION_MS`, defaulting to 30 days (`2592000000` ms).
- `CANDIDATE` tokens use `JWT_CANDIDATE_EXPIRATION_MS`, defaulting to 24 hours; project access and the fixed interview deadline remain authoritative even while the token itself is valid.
- `ONBOARDING` tokens carry the intended tenant ID, use
  `JWT_ONBOARDING_EXPIRATION_MS` (24 hours by default), work only through that
  tenant's subdomain, and cannot authorize tenant business endpoints.
- Passwords use `PasswordEncoder`; hashes never leave persistence.
- JWT secret comes only from environment configuration.
- Do not log JWTs, passwords, OTPs, access credentials, or `.env`.
- Onboarding tokens cannot authorize tenant business endpoints.
- Refresh and server-side token denylisting are not implemented. Browser logout removes client state; an issued token remains cryptographically valid until expiry unless another authorization check rejects it.

## OTP Rules

- OTP Redis keys use `otp:{purpose}:{normalizedEmail}`. Candidate invitation
  purposes include invitation-token context, preventing a code from surviving
  secure-link rotation.
- OTP values are ordinary Redis strings with a ten-minute default TTL.
- Successful verification removes the OTP.
- Expiry and length are configuration-driven within safe limits.
- Rate limits and attempt lockout remain required production hardening.
- Email work must not block the WebFlux event loop.
- OTP and invitation email bodies are never logged. A mail-provider exception propagates so an API cannot report delivery success when no message was sent.
- Candidate OTP mail receives the invitation-resolved canonical tenant
  settings and uses that tenant's company name, allowlisted theme, and logo.
  It has responsive HTML plus a plain-text alternative. The OTP remains
  purpose-scoped and is never inserted into logs or a link.

## Response Safety

Profiles and login responses exclude password hashes, OTP values, encrypted provider keys, internal infrastructure identifiers, and raw persistence records. Authentication failures use safe messages that avoid unnecessary account enumeration.

Persisted platform-admin, tenant-admin, and recruiter accounts all expose
verification metadata through `emailVerified`/`phoneVerified` API properties
backed by Mongo fields `email_verified`/`phone_verified`. Both default false.
The current tenant-admin/recruiter onboarding flow verifies email only; it must
not mark a phone verified. Invite-only candidates are not reusable user
documents, so their OTP verification remains project-access state.
