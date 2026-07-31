# Account Delegation and Recruiter Ownership

Last reviewed: 2026-07-31

## Platform Admin Scope

Platform administrators manage identities and organizations:

- Platform-admin accounts.
- Tenant organizations and tenant-admin accounts.

They do not create, generate, upload, publish, toggle, test, or delete coding projects. The former platform project endpoints under `/api/admin/projects` were removed.

`AdminController` exposes independent tenant CRUD plus tenant-admin onboarding
and update operations. `AdminAuthController` owns platform-admin
login/profile/user CRUD. All responses must remove password hashes.

Tenant create/update multipart requests require company name and one
allowlisted `themeColor`. Creation also requires a supported image logo.
Update may omit a replacement file only when the tenant
already has a stored `companyLogoKey`; that persisted asset satisfies the
mandatory logo contract. The supported theme values are `#EA580C`, `#2563EB`,
`#4F46E5`, `#7C3AED`, `#0F766E`, and `#E11D48`. Missing or crafted values are
rejected server-side rather than trusted as arbitrary frontend CSS.

Tenant-admin creation accepts individual name/email/phone and a selected
existing `tenantId`. It never creates another settings record and never
accepts company/logo/theme. Tenant-admin update changes only individual
identity fields plus the selected existing tenant assignment. Reassignment
does not move recruiters or branding; it recounts both tenants, deactivates an
empty source, and activates a pending destination only when the moved
administrator is already verified.

## Delegated Account Hierarchy

Account creation and access follow one direction:

1. A platform admin creates a tenant through `/api/admin/tenants`.
2. A platform admin assigns one or more tenant administrators to that existing tenant through `/api/admin/tenant-admins`.
3. An authenticated tenant admin lists, creates, and removes recruiters through `/api/tenant-admin/recruiters`.
4. An authenticated recruiter grants candidate access to an owned project and distributes its interview link.
5. A candidate enters only through that project-specific link and OTP verification.

There is no `/api/admin/recruiters` contract. Platform admins cannot list, create, or remove recruiter accounts. Tenant recruiter operations derive and enforce `tenantId` from the authenticated tenant, so one tenant cannot manage another tenant's team.

## Tenant Lifecycle

The shared `tenant_settings` document persists `number_of_admins` and
`is_tenant_active`. Platform-created tenants start with zero administrators
and remain inactive. Assigning administrators recomputes the count; the first
successful tenant-admin login activates a tenant that has never previously
been activated or explicitly disabled. Platform admins can activate/deactivate
a whole tenant through `PATCH /api/admin/tenants/{tenantId}/status`; activation
requires at least one active tenant-admin account, and an explicit
deactivation is never reversed by login.

`DELETE /api/admin/tenant-admins/{id}` soft-removes one tenant administrator,
recalculates the active administrator count, and automatically deactivates the
tenant when the last administrator is removed. Removing one of several
administrators leaves the tenant's existing active/inactive state unchanged.

Tenant-admin and recruiter login plus every already-issued account JWT validate
the current shared tenant setting. Invitation preflight/OTP and every scoped
candidate JWT resolve that same tenant through the owning recruiter/project.
Terminal and screen-stream WebSocket handshakes reuse the same check. An
inactive tenant therefore blocks all tenant admins, recruiters, invitation
sharing, invited candidates, and candidates already taking an assessment
without destroying their rows. HTTP returns stable code `TENANT_INACTIVE`;
real-time transports close with private code `4008`. Reactivation restores
access for otherwise active accounts and unexpired invitations/sessions.

## Shared Tenant Branding

`tenant_settings` is the single source of truth for a tenant's company name,
company logo key, and allowlisted theme. The document `_id` is the tenant ID;
there is no duplicate `tenantId` field in this collection. Every `TenantUser`
and `RecruiterUser` stores that `_id` as its `tenantId` foreign-key reference,
so multiple tenant-admin accounts can independently manage the same
organization without duplicating branding. Recruiter and tenant-admin
login/profile responses resolve branding through that reference;
account-local company fields are not authoritative.

Every active recruiter may read `GET /api/recruiter/branding`; the sanitized
response includes tenant-admin name/email/phone as read-only context plus the
shared brand. Recruiters have no branding write endpoint and cannot update
organization settings by manipulating the client or calling the API directly.
Tenant admins update the shared record through
`PUT /api/tenant-admin/branding`; platform admins update it through tenant
maintenance. A save through either authorized path updates the one
`tenant_settings` record, so every tenant admin and recruiter in that tenant
receives the same branding. Tenant admins may edit their own display name
through `PUT /api/tenant-admin/me`; that personal update does not modify the
shared tenant settings.

Every persisted account has creator provenance:

- `AdminUser.createdBy` stores the creating platform-admin `_id`.
- `TenantUser.createdBy` stores the creating platform-admin `_id`.
- `RecruiterUser.createdBy` stores the creating tenant-admin `_id`.

The value is always derived from the authenticated principal and is never
accepted from a request body. Accounts created by bootstrap/seed code or
inserted manually use the literal `SYSTEM`.

Every persisted user account also stores canonical Mongo booleans
`email_verified` and `phone_verified`. This applies to `admin_users`,
`tenant_users`, and `recruiter_users`; missing values are safely false. Tenant
administrator and recruiter email onboarding sets `email_verified=true` only
after the token-bound password flow completes. There is no phone-verification
flow yet, so `phone_verified` remains false unless a future verified workflow
explicitly changes it. Candidate identities remain in invitation/session
records and do not create a fourth user collection.

The Mongo read adapter recognizes the former camel-case verification keys for
existing account documents. New writes use only the canonical snake-case
field mapping.

## Recruiter Project Scope

Only authenticated recruiters own assessment projects. Project APIs are under `/api/recruiter/projects`.

`ProjectService` requires `Project.ownerId == authentication.getName()` for reads, updates, sharing, settings, recordings, tests, and deletion. Client-supplied owner IDs are never authoritative.

Recruiter features include:

- Manual and AI-assisted project creation.
- ZIP upload, file tree/content editing, and Docker image build.
- Test-case configuration.
- Project metadata and duration (`estimatedMinutes`).
- Candidate invitation/revocation through `ProjectAccess`.
- Per-candidate AI and recording policy.
- Recording/review and interview communication foundations.

## Candidate Invitation

The recruiter UI sends one normalized candidate email per Enter/`+` action. The list-shaped share request remains contract-compatible, and `ProjectService` trims, lowercases, and deduplicates all entries before processing.

A new active `ProjectAccess` is persisted as `PENDING` before the blocking mail operation. Successful delivery sets `INVITED` and `invitationSentAt`; a thrown mail error persists `DELIVERY_FAILED`, returns safe dependency feedback, and leaves the same row available for retry. Email bodies are never logged and delivery exceptions are never swallowed as success.

Invitation and account-onboarding messages use one responsive
HTML/plain-text layout. Their company name, allowlisted accent color, logo, and
subdomain link are derived from the same canonical `tenant_settings` row as
the target account/project. Raster logos are attached inline from private R2;
the narrow public-logo API is only the safe fallback for formats or sizes that
cannot be embedded. The candidate or account-creation payload cannot override
branding or the link host.

Each delivery generates a new 32-byte base64url invitation token and saves only its SHA-256 hash on the access row before email is sent. The email link is `/interview/{token}` and uniquely maps to that candidate/project. Retry rotates the token/hash; recruiter responses never expose either raw token or hash.

Unjoined access rows created before this token contract have no hash and are returned as `LINK_UPDATE_REQUIRED`. The recruiter must explicitly choose `Send secure link`; the normal share mutation upgrades the row, while access-list reads remain side-effect free.

An existing active secure Invited or Joined access row is idempotent: sharing it again does not send another email, clear OTP verification, reset `startedAt`, or change a running deadline. The unjoined pre-token state above is the explicit migration exception. A previously failed delivery can be retried. A revoked candidate receives a new invitation-scoped active record.

Both share and access-list responses use sanitized `ProjectAccessResponse` rows with `SENDING`, `INVITED`, `JOINED`, `COMPLETED`, `EXPIRED`, `DELIVERY_FAILED`, `LINK_UPDATE_REQUIRED`, or `REVOKED` plus applicable invited, joined, and completed timestamps. Ordinary Submit keeps `JOINED`; `COMPLETED` means explicit Finish Test or timer-zero completion, and `EXPIRED` means an elapsed attempt whose browser did not complete the timeout call. `completedAt` is terminal completion time. The response also exposes latest ordinary-submission time, passed/total tests, and elapsed seconds for the recruiter Results tab. Active access lists are newest-first and remain the frontend refresh source of truth.

### Candidate access and Results response

Recruiter ownership is checked before either access read:

| Endpoint | Response |
|---|---|
| `GET /api/recruiter/projects/{projectId}/access` | Paginated `ProjectAccessResponse` rows |
| `GET /api/recruiter/projects/{projectId}/access/{email}` | One sanitized `ProjectAccessResponse` |

The response contract is:

| Field | Source and meaning |
|---|---|
| `id` | Active `ProjectAccess.id` |
| `userEmail` | Normalized invited candidate email |
| `status` | Product state resolved by the backend |
| `active` | Sanitized invitation active flag |
| `grantedAt` / `invitedAt` | Invitation creation/delivery timing |
| `joinedAt` | `ProjectAccess.startedAt` |
| `completedAt` | Newest terminal `ProjectSession.submittedAt` for the exact invitation start |
| `sessionStatus` | Effective persisted/current session state |
| `screenLive` | Current in-process authorized sender presence |
| `lastAccessedAt` | Invitation access metadata |
| `lastSubmissionAt` | Newest ordinary Submit time |
| `lastSubmissionPassedTests` | Passed tests from that latest Submit |
| `lastSubmissionTotalTests` | Total tests from that latest Submit |
| `lastSubmissionElapsedSeconds` | Server seconds from test start to that latest Submit |

The Results tab uses candidate email as the identity. The backend does not
invent or expose a candidate display name because invite/session persistence
contains the normalized email, not a candidate account profile.

The session lookup is scoped by tenant, project, candidate email,
`ProjectAccess.startedAt`, and `active == 1`, then bounded to 100 legacy rows.
The controller resolves lifecycle and results independently:

```text
completedAt = maximum non-null submittedAt
latest result = row with maximum non-null lastSubmissionAt
sessionStatus = ACTIVE when any unexpired ACTIVE row exists,
                otherwise the newest row's ended state
screenLive = current authorized screen-sender registry state
```

This separation prevents an ordinary Submit from making the candidate appear
completed or forcing the recruiter out of live review.

Example sanitized row:

```json
{
  "id": "access-id",
  "userEmail": "candidate@example.invalid",
  "status": "JOINED",
  "active": true,
  "joinedAt": "2026-07-31T10:00:00",
  "completedAt": null,
  "sessionStatus": "ACTIVE",
  "screenLive": true,
  "lastSubmissionAt": "2026-07-31T10:24:00",
  "lastSubmissionPassedTests": 7,
  "lastSubmissionTotalTests": 8,
  "lastSubmissionElapsedSeconds": 1440
}
```

A later Submit replaces the four `lastSubmission*` values. Finish Test later
sets terminal `completedAt` without deleting those latest result metrics.

Legacy databases can contain more than one active access row for the same
project and normalized candidate email. Singular authorization reads select
the newest active row by querying an ordered multi-row stream and taking its
first element; they never use Mongo's uniqueness-enforcing `one()` operator.
Candidate lists expose that email once, and revoke deactivates every matching
active row. This prevents old duplicates from breaking
recording/live/session endpoints with a non-unique-result exception while new
invitations remain idempotent.

## Candidate Submit, Finish, and Deadline Lifecycle

Candidate mutations are not recruiter endpoints, but their outcome drives the
recruiter Candidates and Results tabs:

| Candidate endpoint | Backend action | Recruiter projection |
|---|---|---|
| `POST /api/candidate/projects/{sessionId}/submit` | Runs tests, stores latest metrics, leaves `ACTIVE` | Status stays `JOINED`; Results update |
| `POST /api/candidate/projects/{sessionId}/finish` | Stops runtime, stores `COMPLETED` and actual finish time | Status becomes `COMPLETED`; `completedAt` appears |
| `POST /api/candidate/projects/{sessionId}/timeout` | Finalizes recording/runtime and stores terminal deadline completion | Status becomes `COMPLETED`; `completedAt=expiresAt` |
| Scheduled elapsed fallback | Atomically stores `EXPIRED` | Status becomes `EXPIRED` |

Finish Test and timeout preserve the latest ordinary-submission metrics. A
candidate can therefore finish after a final code review without submitting a
second time; Results continue to show the most recent executed suite.

A future-deadline legacy `SUBMITTED` row from the previous Submit behavior is
normalizable to `ACTIVE`. This compatibility repair does not apply to
`COMPLETED`, an elapsed deadline, or a different invitation start.

Sharing requires `indexingStatus == COMPLETED`, positive `indexedChunkCount`, and a usable current-model document in MongoDB `project_embeddings`. A project with a starter archive additionally requires `imageStatus == READY` and a non-empty published `currentImageId`; READY text without its immutable mapping does not satisfy the backend share boundary. `ProjectService.shareProject` re-verifies index/runtime preparation before access creation. The recruiter frontend disables candidate input until local readiness and keeps one sticky project-setup bar visible through indexing and runtime publication.

`POST /api/recruiter/projects/draft` is the New Challenge entry point. It
immediately stores an owner-scoped `DRAFT` named `Untitled Challenge` and
returns the project ID before the wizard is shown. The frontend then uses
debounced, serialized `PUT /api/recruiter/projects/{projectId}` calls while the
persisted project remains a draft. A refresh, back navigation, upload error, or
finalization error therefore leaves a listable challenge that the recruiter can
open and continue. These calls do not index source or prepare Docker; source
mutations and explicit final Save retain their separate responsibilities.

Every project begins indexing as `NONE` with zero chunks. ZIP upload marks the runtime stale and starts a full background index without invoking Docker. Starter-file update/delete also leaves Docker for final Save and starts the same full MongoDB project-embedding replacement. Dockerfile-path and container-environment changes also mark the runtime stale, while ordinary metadata and LLM-option autosaves preserve an existing READY image. The final-save endpoint persists the complete form and publishes one versioned image without repeating indexing; the former image is retired/removed only after replacement succeeds. Missing starter code, empty/sensitive-only input, a missing system OpenRouter embedding key, or embedding/storage/vector-index failure removes partial project embeddings and sets indexing to `FAILED`, so the challenge cannot be shared until preparation succeeds. Stored vectors carry their embedding-model ID, so vectors from a former provider/model do not satisfy readiness after an embedding-model change.

The candidate flow accepts no candidate email or project input:

1. Start test submits only the opaque token; the backend hashes it, resolves active access, and rejects invalid/revoked/expired links before generating or emailing an OTP to the mapped address.
2. Token plus OTP repeats validation before consuming the token-hash-scoped code.
3. Sets `ProjectAccess.startedAt` once.
4. Creates a candidate project session with a fixed deadline.

The deadline for that invitation is:

```text
startedAt + Project.estimatedMinutes
```

Changing the recruiter project duration later does not mutate a session already tied to the same invitation start.

## Deletion

Recruiter project deletion soft-deactivates:

- The project.
- Candidate access records.
- Screen-recording records.

Candidate screen recording is upload-driven, not recruiter-view-driven. Once display capture is granted, five-second chunks persist whether or not a recruiter watches. Ordinary Submit leaves recording active; Finish Test or timeout finalizes it before terminal session state. Future-deadline legacy `SUBMITTED` rows normalize to `ACTIVE`, while existing compatibility repair for a future-deadline `EXPIRED` row keeps upload and signalling authorization aligned. Recruiter access rows report effective session status plus `screenLive`; the eye refreshes and gives those live signals priority before completed recording lookup.

At countdown zero, the active candidate browser flushes capture and calls `POST /api/candidate/projects/{sessionId}/timeout`. The backend finalizes any remaining recording, stops/removes the candidate containers, and idempotently completes the attempt at the fixed deadline. An atomic scheduled update runs every 30 seconds and persists `EXPIRED` only as the fallback when the candidate closes the browser or cannot complete that call.

Recording transport and review endpoints remain separate from test Submit:

| Endpoint | Authorized role | Purpose |
|---|---|---|
| `POST /api/recruiter/recordings/upload` | Exact scoped `CANDIDATE` | Append/replace one ordered capture segment |
| `POST /api/recruiter/recordings/complete` | Exact scoped `CANDIDATE` | Assemble the single final WebM and mark recording complete |
| `GET /api/recruiter/projects/{projectId}/recordings/{email}` | Owning `RECRUITER` | Read newest completed non-empty recording metadata |
| `GET /api/recruiter/recordings/{recordingId}/content` | Owning `RECRUITER` | Stream the protected final object with range support |

The browser calls recording completion before explicit `/finish`; the finish
endpoint then owns runtime/session completion. Timeout calls
`completeRecordingIfPresent` defensively before runtime teardown. Ordinary
`/submit` invokes neither recording endpoint, so live screen sharing and
recruiter viewing continue.
- User LLM-setting records.

Platform-admin account deletion and tenant-scoped recruiter removal use soft-deactivation semantics where implemented.

## Security Requirements

- Admin role does not imply ownership of recruiter project data.
- Admin role does not grant recruiter-account management; that responsibility belongs to the recruiter’s tenant administrator.
- Recruiter role is insufficient without exact project ownership.
- Candidate access is exact email/project, active, OTP verified, current-invitation, and deadline bound.
- Tenant recruiter operations are tenant scoped.
- Recruiter branding reads derive the tenant from the authenticated recruiter;
  no request may select another tenant, and no recruiter branding write
  contract exists.
- Password hashes, provider credentials, OTPs, JWTs, storage internals, and container IDs are never returned unnecessarily.
## Paginated directories

Platform admins, tenants, tenant administrators, tenant recruiters, recruiter
projects, and project candidate access rows return
`ApiResponse<PageResponse<T>>`. Query parameters are zero-based `page`, bounded
`size` (maximum 100), escaped `search`, endpoint-specific filters, and
allowlisted `sortBy`/`sortDirection`. The count and page query execute in
Mongo; controllers do not collect complete directories.
