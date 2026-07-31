# Backend Architecture Reference

This file is the technical map of `mutex-backend-service`. Read it before changing runtime behavior, routes, authentication, persistence, execution containers, AI, recordings, or cross-service contracts. It documents the implementation as it exists on 2026-07-31; statements under **Known debt** describe gaps and must not be mistaken for finished guarantees.

## 1. Service identity

- Product: Mutex, a role-based invite-only technical-assessment, project-authoring, and tenant-management platform.
- Repository: `mutex-backend-service`.
- Application source root: `main/`.
- Java package root: `com.mutex`.
- Entry point: `main/src/main/java/com/mutex/main/MainApplication.java`.
- Build wrapper: `main/mvnw`.
- Canonical local startup command: `./run.sh` from the service root.
- Default local origin: `http://localhost:8080`.
- API style: reactive REST plus SSE and WebSocket channels.
- Persistence: MongoDB Atlas through reactive Spring Data.
- Managed infrastructure: MongoDB Atlas, Aiven Redis/Valkey over TLS, and Cloudflare R2.
- Dynamic workload infrastructure: per-session execution containers created through the laptop Docker daemon.

## 2. Technology inventory

| Concern | Implementation |
|---|---|
| Language/runtime | Java 21 |
| Framework | Spring Boot 3.3.5 |
| HTTP model | Spring WebFlux / Project Reactor |
| Security | Spring Security WebFlux, custom JWT filter, JJWT 0.12.6 |
| Database | Reactive MongoDB |
| Cache/ephemeral data | Reactive Redis |
| Background preparation | Project Reactor with bounded background indexing |
| Live transport | Spring WebSocket, SSE, WebRTC signalling relay |
| Validation | Jakarta Bean Validation |
| API discovery | SpringDoc OpenAPI 2.5 |
| Email | Spring Mail |
| Container control | Docker Java 3.3.6 |
| Archive handling | Apache Commons Compress and ZIP APIs |
| JSON | Jackson |
| Boilerplate reduction | Lombok |
| Local development | Maven wrapper, external managed data services, optional DevTools |

## 3. Local runtime topology

The backend itself runs on the laptop. MongoDB, Redis/Valkey, and object storage
are managed external services; no repository Compose stack is part of normal
startup.

```text
Browser / mutex-web-service
             |
             | REST, SSE, WS
             v
localhost:8080 — local Spring Boot JVM
       |            |              |              |
       v            v              v              v
 MongoDB Atlas  Aiven Valkey  Cloudflare R2  Docker socket
                  TLS                            |
                                                 v
                                        execution containers
```

- `run.sh` uses `set -a` to source and export only the trusted shell-compatible service-root `.env`, then restores `set +a`; no secondary override file or `.aiven/` directory participates in startup.
- `.env` supplies the required managed-service endpoints and credentials.
  `run.sh` validates required variable names without printing values, rejects a
  local Redis endpoint, and requires Redis TLS.
- MongoDB remains external Atlas. Redis/Valkey uses host, port, username,
  password, database, and TLS settings. Cloudflare R2 uses its account,
  access-key, secret-key, and bucket values.
- Kafka is intentionally absent: the backend has no Kafka dependency,
  configuration bean, producer, consumer, topic contract, Spring property, or
  environment variable. Background code indexing runs directly through a
  bounded Reactor job.
- `docker-compose.yml`, `main/compose.yaml`, and the Spring Boot Compose runtime
  dependency are absent. `run.sh` does not inspect, start, stop, or create
  dependency containers.
- It changes into `main/` and runs `./mvnw spring-boot:run` as its foreground
  child.
- Ctrl+C stops only the local JVM. Managed Aiven/Atlas services continue independently.
- Dynamic project execution still uses the local Docker daemon through Docker Java; removing dependency containers does not remove the IDE terminal/execution-container requirement.
- Port `8080` conflicts are operational state. Identify and stop the stale listener; do not silently move the backend or edit application contracts to evade the conflict.

## 4. Bootstrap and request lifecycle

1. `MainApplication` starts component scanning and scheduling.
2. Configuration creates MongoDB, Redis, R2, Docker, CORS, OpenAPI, static-resource, WebSocket, and security components.
3. An incoming REST request passes through the WebFlux security chain.
4. `JwtAuthFilter` reads only `Authorization: Bearer <token>`, validates its
   signature/expiry/claims, resolves account principals through their
   role-specific active-only repository, and requires the current shared
   tenant setting for `TENANT_ADMIN`, `RECRUITER`, and invitation-scoped
   `CANDIDATE` identities before placing the principal and `ROLE_<role>` into
   the reactive context.
5. Route matchers determine whether the request is public, authenticated, or role-restricted.
6. Controllers validate transport input and delegate to services.
7. Services enforce business rules and ownership, call reactive repositories or integrations, and return `Mono` or `Flux`.
8. Controllers usually return `ApiResponse<T>`; streaming and proxy endpoints intentionally use transport-specific responses.
9. `GlobalExceptionHandler` translates known failures. Some controller-local response patterns still differ and are listed as debt.

## 5. Package map and responsibility boundaries

```text
com.mutex.main
  MainApplication

com.mutex.config
  SecurityConfig, CorsConfig, WebSocketConfig, OpenApiConfig
  DockerConfig, RedisConfig, R2Config

com.mutex.storage
  R2StorageService, PublicAssetController

com.mutex.common
  ApiResponse, ApiException, GlobalExceptionHandler
  EmailUtil, EncryptionUtil, HealthController

com.mutex.auth
  AuthController, AuthService, JwtService, JwtAuthFilter, OtpService
  RecruiterUser, TenantUser, UserRole
  auth request/response DTOs and reactive repositories

com.mutex.project
  ProjectController, ProjectService, ProjectSessionService
  ProjectGeneratorService, Project, ProjectSession, ProjectFile, LlmOption
  project DTOs and repositories

com.mutex.admin
  AdminAuthController, AdminController
  AdminUser and AdminUserRepository

com.mutex.tenant
  TenantAdminController, TenantSettings, TenantSettingsRepository,
  and tenant-administration flows

com.mutex.recruiter
  RecruiterController, ScreenRecordingService
  ProjectAccess, ScreenRecording
  recruiter DTOs and repositories

com.mutex.terminal
  TerminalController, PreviewProxyController
  TerminalWebSocketHandler, ScreenStreamWebSocketHandler
  DockerTerminalService, TerminalSession and repository

com.mutex.execution
  ExecutionController, TestCaseExecutionService
  TestCase, TestSuite, Param, ExecutionResult

com.mutex.ai
  AiChatController, AiChatService, CodeIndexingService, LlmModelFetchService
  LlmApi abstraction and OpenAI/OpenRouter/Claude/Gemini adapters
  MCP client/mapping, chat models/DTOs/repository

com.mutex.interview
  InterviewChatController, InterviewChat and repository
```

Controllers own HTTP details, services own orchestration and authorization-sensitive business logic, repositories own persistence queries, models own stored shape, and DTOs own public request/response shape. Do not return password hashes, encrypted credentials, internal storage keys, or other persistence-only fields.

## 6. Route and authorization matrix

### Public or specially permitted

- `OPTIONS /**`: CORS preflight.
- `/health`: health response.
- Exact login routes: `POST /api/auth/login/tenant-admin`,
  `POST /api/auth/login/recruiter`, and `POST /api/admin/auth/login`.
- Exact candidate-entry routes: invitation `GET` preflight and its `POST`
  OTP/verify operations.
- Exact account-onboarding route for pending tenant admins and recruiters:
  `POST /api/tenant-admin/public/onboard`.
- Exact `GET /api/public/logos/{filename}`: public tenant-logo streaming. No
  other method on that path inherits public access.
- Exact `POST /api/public/contact`: bounded public website contact submission.
  It is validated, honeypot-filtered, rate-limited, and SMTP-delivered. No
  other `/api/public/**` route inherits public access.
- Exact terminal and screen WebSocket handshake paths are permitted at the
  HTTP upgrade layer only; their handlers perform JWT, role, tenant,
  ownership, invitation, and session authorization before allocating state.
- Swagger/OpenAPI routes require `ADMIN`.

### Authenticated or role-limited

- Exact `/api/auth/me` and `/api/auth/session`: authenticated, with
  method-level role guards on profile operations.
- `/api/admin/**`: `ADMIN`.
- `/api/tenant-admin/**`: `TENANT_ADMIN`, except public onboarding.
- Recording upload and completion exceptions: `CANDIDATE`, with matching
  identity/session checks in the recording service.
- `/api/recruiter/**`: `RECRUITER` after the recording exceptions.
- `/api/candidate/**`: `CANDIDATE`.
- `/api/chat/**`, `/api/execution/**`, and `/api/preview/**`: `CANDIDATE`.
- `/api/terminal/**`: `RECRUITER`.
- `/api/interview/chat/**`: `RECRUITER` or `CANDIDATE`, with pair ownership
  checked by the service.
- Remaining unmatched routes: denied.
- Admin, tenant-admin, candidate execution/project/chat/preview, terminal, and
  candidate recording handlers also carry method-level role guards where their
  controller layout permits it.

Matcher ordering is security behavior. Exact exceptions must precede broader wildcards.

## 7. Complete HTTP endpoint inventory

### Authentication and profiles — `/api/auth`

- `POST /login/tenant-admin`: tenant administrator login.
- `POST /login/recruiter`: recruiter login.
- `POST /verify-email`: validate an OTP.
- `POST /resend-otp`: issue a replacement verification OTP.
- `GET /candidate-invitations/{invitationToken}`: perform the same invitation, deadline, active-project, and live code-index readiness checks without creating or sending an OTP. Return the project owner's current tenant company name, public logo key, and allowlisted theme for candidate presentation. An incomplete project is normal `200` availability data with `ready: false` and the same branding; invalid/expired links retain their terminal error response.
- `POST /candidate-invitations/{invitationToken}/otp`: hash the opaque token, resolve active access, validate project/deadline and live code-index readiness, and send OTP to the stored candidate email.
- `POST /candidate-invitations/{invitationToken}/verify?otp=...`: repeat token/access/deadline/readiness validation, consume the token-scoped OTP, and return candidate JWT plus mapped project ID and resolved tenant branding.
- `GET /me`: return the sanitized current recruiter profile or an
  invitation-scoped candidate profile with live tenant company/logo/theme.
- `PUT /me`: update the recruiter display name; tenant admins use their tenant endpoint.

Tenant-admin and recruiter `LoginResponse` payloads include the persisted
`tenantId`; organization company/logo/theme fields are composed from the
matching `tenant_settings` document rather than either account row.

There is currently no implemented `POST /api/auth/signup/recruiter`, even though the frontend service exposes a client helper for it.

### Candidate project sessions

- `POST /api/candidate/projects`: create or resume a session for an active, OTP-verified recruiter invitation. The service resolves the newest active session for the exact project/candidate pair through a derived repository query, then either resumes the same invitation or retires an earlier invitation's active session before creating a new one.
- `GET /api/candidate/projects`: list the candidate's sessions.
- `GET /api/candidate/projects/{id}`: load one owned session after invitation/deadline validation and authoritative live code-index readiness verification.
- `PUT /api/candidate/projects/{id}/files/content`: update a session file.
- `GET /api/candidate/projects/{id}/files/content`: read a session file.
- `GET /api/candidate/projects/{id}/tree`: obtain the file tree.
- `GET /api/candidate/projects/{id}/download`: download the project archive.
- `POST /api/candidate/projects/{id}/submit`: run tests and record the latest
  submission metrics while keeping the session active.
- `POST /api/candidate/projects/{id}/finish`: explicitly finish an active
  candidate test, stop its runtime, and persist terminal completion.
- `POST /api/candidate/projects/{id}/timeout`: idempotently complete an
  at/past-deadline candidate test and stop its runtime.
- `PUT /api/candidate/projects/{id}/timer`: persist elapsed seconds.
- There is no public template list, empty learner project, or general candidate catalog.

### Execution — `/api/execution`

- `POST /projects/{projectId}/run`: execute public/private test cases and return structured results.

### AI chat — `/api/chat`

- `POST /{projectId}/message`: send a chat request and stream model chunks as `text/event-stream`.
- `GET /{projectId}/history`: load chat history for the authenticated user/project.
- `DELETE /{projectId}/history`: clear history.

### Recruiter — `/api/recruiter`

- `POST /llm/models/fetch`: query provider model metadata for OpenAI, OpenRouter, Anthropic, or Google Gemini. OpenRouter uses the fixed `https://openrouter.ai/api/v1/models?output_modalities=text` endpoint with Bearer authentication.
- `POST /llm/tools/discover`: validate a supported stdio MCP configuration and return its sanitized tool name/description catalog.
- `GET|POST /mcp-servers`: list safe recruiter-owned MCP registrations or verify and create one. Creation encrypts the complete write-only stdio configuration and stores one or more explicitly selected live tools.
- `PUT|DELETE /mcp-servers/{serverId}`: reverify/update an owned registration while reusing its saved encrypted connection when `mcpConfig` is omitted, or soft-delete it.
- `POST /mcp-servers/{serverId}/discover`: decrypt an owned saved registration server-side, rediscover its live tools, and return only sanitized names/descriptions.
- `POST /projects/{projectId}/skills/upload`: owner-authorized multipart skills ZIP upload.
- `POST /projects/generate`: generate project material with an LLM.
- `POST /projects`: create a recruiter-owned project.
- `POST /projects/draft`: immediately persist an empty recruiter-owned
  `DRAFT` and return its real project ID before the challenge wizard opens.
- `GET /projects`: list the current recruiter's projects.
- `GET /projects/{projectId}`: read an owned project.
- `POST /projects/{projectId}/index`: owner-authorized full-index retry. It starts background indexing and does not build Docker.
- `PUT /projects/{projectId}`: persist project data without Docker preparation.
- `PUT /projects/{projectId}/finalize`: final-save the complete project payload and publish one replacement image when an archive exists; it preserves the upload/edit-maintained code index.
- `DELETE /projects/{projectId}`: delete/deactivate an owned project.
- `POST /projects/{projectId}/upload`: persist a ZIP, mark runtime preparation stale, and start a full replacement index without invoking Docker.
- `PUT /projects/{projectId}/files`: write/replace a file, mark the runtime stale, and start a full MongoDB project-embedding replacement.
- `DELETE /projects/{projectId}/files`: delete a file, mark the runtime stale, and start a full MongoDB project-embedding replacement.
- `GET /projects/{projectId}/files-tree`: list the archive tree.
- `GET /projects/{projectId}/file-content`: read one file.
- `PUT /projects/{projectId}/testcases/{tcId}`: update a test case.
- `DELETE /projects/{projectId}/testcases/{tcId}`: remove a test case.
- `POST /projects/{projectId}/share`: process normalized candidate invitations and return persistent sanitized access rows. Active Invited/Joined invitations are idempotent; failed delivery is retryable.
- `GET /projects/{projectId}/access`: list active grants newest-first as sanitized product status rows. Each row includes terminal `completedAt` plus the latest ordinary-submission timestamp, passed tests, total tests, and elapsed seconds for the same project/candidate.
- `PUT /projects/{projectId}/access/{email}/revoke`: revoke a grant.
- `GET /projects/{projectId}/recordings/{email}`: return the newest completed non-empty recording metadata for one candidate.
- `POST /recordings/upload`: append an authenticated ordered transport segment to the candidate session's single server-side WebM object.
- `POST /recordings/complete`: finalize the candidate session's single recording.
- `GET /projects/{projectId}/video-recordings/candidates`: list candidates with persisted non-empty recordings.
- `GET /projects/{projectId}/video-recordings/candidates/{candidateEmail}`: list one candidate's persisted recordings.
- `GET /recordings/{recordingId}/content`: authorize by recording ID and stream the complete video object.

`GET /projects/{projectId}/access` and share responses enrich each row with terminal `completedAt`, effective `sessionStatus`, `screenLive`, and the newest non-null `lastSubmission*` metrics, where `lastSubmissionElapsedSeconds` is measured from `accessStartedAt` (falling back to session creation) to the latest Submit. Status resolution inspects all active persistence rows for the project/candidate: any unexpired stored `ACTIVE` session wins as `ACTIVE`; an unexpired legacy `SUBMITTED` row is normalized to `ACTIVE`; otherwise the newest row supplies the ended state, with a missing/past deadline mapped to `EXPIRED`. Ordinary Submit never changes the active status. The sibling recruiter eye refreshes access on click and prioritizes `screenLive` or effective `ACTIVE` before requesting recording metadata. Only when neither live signal exists does it consider the newest playable completed recording.

Explicit `POST /api/candidate/projects/{sessionId}/finish` accepts an active
session and the legacy `SUBMITTED` state, stops/removes the
candidate runtime, and persists `COMPLETED` with `submittedAt` set to the
finish time. It is idempotent for an already `COMPLETED` session. Browser
capture finalization occurs before this call; ordinary Submit must not
finalize recording or stop any runtime.

At countdown zero, the candidate calls idempotent `POST /api/candidate/projects/{sessionId}/timeout`. The browser flushes/finalizes capture first; the backend accepts an at/past-deadline `ACTIVE` or fallback-`EXPIRED` row, finalizes any remaining recording, stops/removes every running container for that session, and saves `SUBMITTED` with `submittedAt = expiresAt`. That active-browser path therefore appears as `COMPLETED`. `ProjectSessionService` also performs an atomic scheduled update of elapsed `ACTIVE` sessions every 30 seconds, so a closed/offline browser still becomes `EXPIRED` without another candidate request.

Singular `ProjectAccess` resolution is legacy-duplicate tolerant: repositories
limit to the newest active row ordered by `grantedAt` and `_id`. Access-list
delivery deduplicates normalized email, and revoke updates all matching active
rows. Singular active-recording resolution uses the equivalent newest
`startedAt`/`_id` ordering.

### Tenant administration — `/api/tenant-admin`

- `GET /me`: sanitized tenant profile.
- `PUT /me`: display-name update with password hash removed from output.
- Multipart `PUT /branding`: update only the authenticated tenant's company
  name, allowlisted theme, and optional replacement logo.
- `GET /recruiters`: list recruiters belonging to the current tenant.
- `POST /recruiters`: create a pending recruiter under that tenant from
  normalized name/email only, generate a limited onboarding token, and email
  `/recruiter/onboard`; no administrator-supplied password is accepted.
- `DELETE /recruiters/{id}`: remove/deactivate a tenant-owned recruiter.
- `POST /public/onboard`: resolve the signed subject/email to a pending tenant
  admin or recruiter, hash their chosen password, and activate the account.

### Recruiter tenant branding — `/api/recruiter/branding`

- `GET`: resolve the authenticated recruiter, require its active tenant, and
  return read-only primary active tenant-admin name/email/phone plus
  tenant-owned company name, logo key, allowlisted theme, and update timestamp.
  When a tenant has multiple admins, the oldest active account is the
  deterministic contact while branding still comes from shared settings.
- No recruiter write endpoint exists. Recruiters consume the shared brand but
  cannot open or update organization settings, including through direct API
  calls.
- `tenant_settings` is authoritative. Login and profile responses resolve it by
  the Mongo document `_id` stored as each account's `tenantId`, so every tenant
  admin and recruiter in one tenant sees the same brand.

### Platform administration

`/api/admin/auth`:

- `POST /login`, `GET /me`, `GET /users`, `POST /users`, `PUT /users/{id}`, `DELETE /users/{id}`.

`/api/admin`:

- Tenants: `GET /tenants`, multipart `POST /tenants`, multipart
  `PUT /tenants/{tenantId}`. Each document represents one organization and
  uses its Mongo `_id` as the tenant ID; no duplicate `tenantId` field is
  stored. It owns a unique DNS-label `subdomain`, company name,
  persisted-or-replacement logo, allowlisted
  theme, administrator count, and lifecycle state.
- Tenant admins: `GET /tenant-admins`, multipart `POST /tenant-admins`, and
  multipart `PUT /tenant-admins/{id}`. Create requires individual name,
  email, phone, and a selected existing `tenantId`; update changes the
  individual account fields and may select another existing tenant. It never
  writes shared branding and recounts both tenant lifecycles on reassignment.
- `DELETE /tenant-admins/{id}` soft-deactivates one administrator, recomputes
  `number_of_admins`, and sets `is_tenant_active=false` when no active admin
  remains.
- `PATCH /tenants/{tenantId}/status` is the platform-admin whole-tenant
  activation control. Activation is rejected when the tenant has no active
  administrators.

There are no platform-admin recruiter or project-authoring endpoints. The account delegation chain is deliberately separated: platform admin creates a tenant, assigns tenant admins to that tenant through `/api/admin/tenant-admins`, tenant admins manage their own recruiters through `/api/tenant-admin/recruiters`, and recruiters invite candidates through owned-project access APIs.

### Interview communication — `/api/interview/chat`

- `GET /{projectId}/{candidateEmail}`: load project/candidate messages.
- `POST /api/interview/chat`: append a message.

### Terminal and preview

- `GET /api/terminal/approvals/{projectId}`: list in-process pending commands after recruiter project-ownership verification.
- `POST /api/terminal/{sessionId}/approve-command?approved=...`: apply one recruiter-owner-authorized decision.
- `/api/preview/{sessionId}/{port}/**`: proxy HTTP traffic to a mapped execution-container port.

## 8. WebSocket channels

- `/ws/terminal/{sessionId}` connects a browser terminal to a Docker-backed candidate session.
- `/ws/screen/{projectId}/{candidateEmail}` relays screen-sharing/WebRTC
  signalling messages.
- WebSocket handler mapping order is `-1` so it takes precedence over ordinary handlers.
- The terminal handler validates the candidate query JWT, role, exact access
  ID, project, email, invitation start, active session, and deadline before
  resolving a prepared image/container.
- Screen sender/receiver routing is accepted only after JWT validation: sender
  email must match an active OTP-verified unexpired candidate session, and the
  receiver must resolve to an active recruiter account that owns the project.
- Query-token transport and frame/rate limits remain production debt. Socket
  origins use the same explicit trusted-origin patterns as REST.

## 9. Domain model and MongoDB collections

All major collections use an integer `active` field for soft-deletion/filtering and timestamps where implemented.

| Collection/model | Important stored fields |
|---|---|
| `admin_users` / `AdminUser` | id, active, email, passwordHash, name, `email_verified`, `phone_verified`, creator admin ID or `SYSTEM` in `createdBy`, createdAt |
| `recruiter_users` / `RecruiterUser` | id, active, name, companyEmail, passwordHash, website, tenantId, `email_verified`, `phone_verified`, creator tenant-admin ID or `SYSTEM` in `createdBy`, role, timestamps; tenant branding is resolved from `tenant_settings` |
| `tenant_users` / `TenantUser` | individual tenant-admin account: id, tenantId, active, name, email, passwordHash, phone, `email_verified`, `phone_verified`, creator admin ID or `SYSTEM` in `createdBy`, role, timestamps |
| `tenant_settings` / `TenantSettings` | `_id` as the canonical tenant ID, unique sparse `subdomain`, authoritative shared company name, R2 logo key, allowlisted `themeColor`, `number_of_admins`, `is_tenant_active`, one-time `activatedAt`, timestamps; no duplicate tenant-ID field |
| `projects` / `Project` | id, tenantId, active, ownerId, name, description, readme, difficulty, tags, languages, category, archive key, tests, Dockerfile path, estimated minutes, LLM options, status, indexing status, indexedChunkCount, image readiness/mapping, encrypted environment metadata, timestamps |
| `recruiter_mcp_servers` / `RecruiterMcpServer` | id, tenantId, ownerId, active, normalized/display label, stdio command/args, environment-variable names, selected sanitized tool descriptors, encrypted complete MCP configuration, verification/update timestamps |
| `project_embeddings` / `ProjectEmbedding` | id, tenantId, projectId, fileName, filePath, chunkIndex, source content, embeddingModel, fileEmbedding, createdAt; Atlas vector index pre-filters on tenant/project/model |
| `project_sessions` / `ProjectSession` | id, tenantId, active, projectId, candidateEmail, status, elapsedSeconds, access/deadline/completion timestamps, latest submission timestamp/passed/total/elapsed metrics |
| `terminal_sessions` / `TerminalSession` | id, tenantId, active, projectSessionId, candidateEmail, container ID/name, project-image reference, status, creation/deadline timestamps |
| `project_access` / `ProjectAccess` | id, tenantId, active, projectId, normalized candidateEmail, unique sparse `invitationTokenHash`, OTP/verification state, delivery status, grant/attempt/sent/start/last-access timestamps |
| `project_images` / `ProjectImage` | id, tenantId, immutable project/recruiter image tag and Docker image ID mapping, build revision/provenance, encrypted runtime-environment snapshot, status, timestamps |
| `video_recordings` / `ScreenRecording` | id, tenantId, active, projectSessionId, recruiter/project/candidate relationship, one storageKey, content type, state, timestamps, duration/size |
| `chat_sessions` / `ChatSession` | id, tenantId, active, projectSessionId, candidateEmail, selected project LLM option, message list, timestamps |
| `interview_chats` / `InterviewChat` | id, tenantId, projectId, candidate email, sender, message, timestamp |

Do not rely on outdated names such as `files` or `containerId` in `ProjectSession`; the current model stores archive/session metadata and Docker state separately in `TerminalSession`.

Except for platform-global `admin_users`, every account and business-resource
document carries the canonical `tenant_settings._id` as `tenantId`. Request
handling resolves a trusted subdomain to that canonical ID first; repository
queries then include `tenantId` together with resource ID, owner/access
identity, and active state where applicable. Child records are also checked
against their parent project's or project session's tenant. Tenant separation
must happen in the Mongo query itself rather than by loading an unscoped row
and filtering it afterward.

## 10. Identity, roles, and token behavior

- Product roles: `ADMIN`, `TENANT_ADMIN`, `RECRUITER`, and invite-only `CANDIDATE`.
- Limited `ONBOARDING` authority is emitted only for tenant activation and is not a business role.
- JWTs include the account identifier as subject plus email/role claims.
  Tenant-admin, recruiter, candidate, and onboarding tokens also carry the
  canonical tenant ID.
- `TenantRequestResolver` derives tenant context from the trusted browser
  Origin first (required when browsers call a central API host) and falls back
  to the same-origin request Host. It extracts one non-reserved DNS label,
  resolves the unique `tenant_settings.subdomain`, and uses that document's
  `_id` as the only canonical request tenant. Every tenant-scoped HTTP request
  and terminal or screen WebSocket handshake must match subdomain → tenant
  settings → JWT → current account/access → requested resource. A browser
  payload, query value, or custom header cannot select a tenant.
- Every tenant-admin/recruiter account JWT resolves the current active account,
  requires its persisted role and verified email, and then resolves the shared
  tenant settings. `is_tenant_active=false` rejects both roles, including
  tokens issued before deactivation.
- `JwtService` chooses expiry by authority: `ADMIN`, `TENANT_ADMIN`, and `RECRUITER` use the 30-day account lifetime; `CANDIDATE` and `ONBOARDING` remain limited to 24 hours.
- Candidate JWT subject must equal its email claim and its required claims bind
  the token to `tenantId`, `projectId`, and `projectAccessId`. The central
  filter resolves that exact active, OTP-verified, started access row and the
  current tenant on every request. Controllers and transport handlers then
  bind the requested session to the same project, email, access ID, and
  invitation `startedAt`; the session status and fixed deadline remain
  authoritative.
- Invitation preflight, OTP send, and OTP verification resolve the project
  owner's tenant before consuming OTP capacity. Inactive tenants return `403`
  with stable code `TENANT_INACTIVE`.
- `TenantAccessService` is the shared policy component used by the JWT filter,
  invitation flow, terminal handler, and screen authorization. Authorization
  is composed at request/handshake time rather than inherited through
  controller base classes.
- Tenant onboarding uses a limited `ONBOARDING` token; initial tenant data can exist before password completion.
- Passwords are hashed and must never be logged or returned.
- Profile update names are trimmed and constrained to 2–120 characters.
- Recruiter profile reads/updates use `/api/auth/me`; tenant admins use `/api/tenant-admin/me`; platform admins use admin-user APIs.
- `AuthService.getCurrentUser` is not the tenant-profile path; tenant behavior remains inside the tenant controller/service flow.

## 11. Project and assessment lifecycle

1. A recruiter creates an owned assessment project.
2. Source is stored as an R2 ZIP object referenced by `projectArchiveKey`.
3. Recruiter invitation generates a 256-bit opaque URL token, persists only its SHA-256 hash with `PENDING`, and emails `/interview/{rawToken}`. It becomes `INVITED` only after mail delivery; failure persists `DELIVERY_FAILED`, and retry rotates the token/hash. Duplicate active Invited/Joined requests do not resend or reset candidate state.
4. Start-test and OTP-verification requests carry no email/project. Auth validates token shape, hashes it, resolves the active access mapping, derives normalized email/project, resolves the project owner's recruiter tenant, and rejects invalid/revoked/inactive/deadline-expired links before OTP creation and again before verification. OTP purpose contains the token hash. After a valid OTP, `ProjectAccess.startedAt` is set once and `CandidateLoginResponse` returns the mapped project ID, tenant ID, and current company/logo/theme for candidate presentation.
4a. Pre-token, unjoined access rows resolve to `LINK_UPDATE_REQUIRED`; the recruiter share action upgrades one row and emails its rotated secure link. Listing access remains read-only.
4b. A still-valid candidate JWT may have been issued for another project link, so `ProjectSessionService` independently requires OTP-verified access and `startedAt` for the requested project. An active but unverified row raises `ApiException` code `CANDIDATE_VERIFICATION_REQUIRED`; `GlobalExceptionHandler` exposes that code in `ApiResponse` for deterministic client recovery.
5. File reads/writes operate on the stored archive and/or running execution container depending on service path.
6. Execution uses configured test cases (`http`, `file_exists`, or `command`) and separates public and private result visibility.
7. Timer updates persist `elapsedSeconds`.
8. Submit executes tests and replaces the session's latest-result metrics
   without changing its active status.
9. Finish Test is the explicit early-completion mutation: it stops the runtime
   and persists `COMPLETED`. Timer expiry follows its existing terminal
   timeout path.
10. Recruiter candidate access is represented separately by `ProjectAccess` and OTP-based login.

Ownership must be checked from the authenticated identity, never accepted from a request body. Recruiter project services resolve projects by ID and owner; candidate sessions check the JWT email against `ProjectSession.candidateEmail` and active `ProjectAccess`.

## 12. Docker terminal and preview architecture

- `DockerConfig` honors the configured `docker.host` URI (default `unix:///var/run/docker.sock`) instead of replacing it with an OS-hardcoded socket.
- `DockerTerminalService` talks to that Docker endpoint for candidate terminal/test workloads. Upload-time image prebuild first pings Docker and is safely skipped with one concise warning when the optional local runtime is unavailable; project preparation and invitation do not fail because of that background optimization.
- It chooses or builds/pulls an image, creates a TTY container, opens stdin/stdout/stderr, and uses `/workspace`.
- Containers expose ports `3000`, `5173`, `8080`, and `4200`, mapped to random host ports.
- Host configuration applies `docker.memory-mb` converted to bytes, `docker.cpu-quota`, bridge networking, and no auto-remove.
- Template archives are extracted into `/workspace` when the image is not already a prebuilt Mutex template image.
- Terminal session metadata is persisted separately from the project session.
- Candidate workspace containers store the same fixed `expiresAt` as the candidate session.
- Candidate workspace operations use `ProjectSessionService.getAuthorizedCandidateSession`, which accepts a future-deadline `active` value from manual/legacy test data or the former submit-ends-session `SUBMITTED` state, persists canonical `ACTIVE`, and rejects completed, unknown, or elapsed states. The project-detail read may still return ended metadata so the frontend can render its terminal state, but files, terminal, execution, AI, candidate chat, and screen sending require the active predicate.
- `ProjectSessionService.isActiveAt` is the shared status/deadline predicate used by AI chat, candidate-recruiter chat, and screen sender authorization. This prevents the former split where a terminal opened while those three features returned `403` for the same manually lowercased session status.
- `DockerTerminalService` keeps a cached in-flight `Mono<TerminalSession>` per candidate session while lookup/create/save is running. Concurrent WebSocket subscribers share that result, and the entry is removed on termination so later reconnects re-check the persisted running session.
- `ProjectEnvironmentService` validates at most 100 dotenv variables/32 KB, normalizes `KEY=VALUE` input, rejects runtime-reserved names, AES-GCM encrypts the normalized content, and fingerprints it. `Project` stores the ciphertext in MongoDB as `env`; each immutable `ProjectImage` mapping retains the matching encrypted configuration/revision internally with Jackson secret omission. Public recruiter reads expose only `environmentConfigured`. Container creation decrypts the exact published mapping snapshot and supplies it with Docker `withEnv`, never a workspace `.env` file or Docker build layer.
- A scheduled cleanup runs every minute and stops/removes running workspace containers only when `expiresAt` is reached; keyboard or WebSocket inactivity never shortens the allocated interview.
- Test-run containers are separate, short-lived workloads and are removed after execution.
- Preview proxy is candidate-only, resolves the authenticated candidate's
  exact active project session before looking up its running terminal, and
  preserves authorization errors instead of converting them into proxy
  failures. It accepts only the server-approved application ports and strips
  the Mutex authorization/cookie and hop-by-hop headers before forwarding into
  candidate-controlled code.
- The terminal command gate uses centralized `TerminalCommandPolicy` plus an owning-recruiter approval flow. Compound shell syntax and destructive/network/privileged commands are never automatically allowed; the policy remains a workflow guardrail rather than a complete sandbox.
- Container network mode is currently `bridge`, not network isolation. The configuration default described as `none` is not what container creation applies.

## 13. AI architecture

- `LlmApi` defines a provider abstraction.
- `LlmApiFactory` selects OpenAI, OpenRouter, Claude/Anthropic, or Gemini/Google behavior using the provider names emitted by the frontend.
- `OpenRouterApi` extends the OpenAI-compatible streaming adapter, fixes the base URL to `https://openrouter.ai/api/v1`, and sends `X-OpenRouter-Title: Mutex`; it therefore keeps existing OpenAI-format SSE and MCP tool-call mapping.
- `LlmModelFetchService` discovers provider models for recruiter configuration. Its dedicated model-catalog client has an 8 MiB in-memory response limit so OpenRouter's larger catalog is supported without making every application `WebClient` unbounded. The response separates `inputTokenLimit` from `outputTokenLimit`; no duplicate token-limit alias is persisted or returned.
- OpenRouter model-catalog failures are translated at the provider boundary: rejected keys/credits/permissions become safe form errors, rate limiting remains HTTP 429, and provider/network failures become HTTP 502. An upstream OpenRouter 401 is deliberately not exposed as a Mutex API 401 because the latter represents an expired Mutex login session in the browser.
- Because catalog discovery is an idempotent GET, one `WebClientRequestException` receives exactly one retry after a 500 ms backoff. HTTP status errors, decoding/size failures, and all chat/tool requests are not retried by this policy.
- Recruiter project create/update accepts `llmOptions`; raw `apiKey` input is encrypted with `EncryptionUtil` before Mongo persistence, cleared from the stored object, and existing encrypted credential material is preserved by stable option ID when the browser sends a sanitized option back without a key.
- `LlmOption.encryptedApiKey` and raw input `apiKey` stay excluded from normal
  project HTTP responses and diagnostic `toString()`. New raw input is
  encrypted and cleared at the project write boundary. The separate
  `GET /api/recruiter/projects/{projectId}/llm-options/{optionId}/credential`
  route verifies recruiter role plus project ownership and returns only the
  decrypted key needed to prefill that owner's edit form.
- `AiChatService` loads the selected option from the owning `Project` and decrypts it into a short-lived runtime copy immediately before provider-client construction. There is no candidate-specific LLM settings collection.
- `AiChatController` explicitly frames every assistant chunk as a named `ServerSentEvent<ChatStreamChunk>`. Its JSON `{ "content": ... }` payload preserves whitespace-prefixed model tokens that plain SSE string data can lose. `AiChatService` logs request start/completion/failure without prompt or credential content, rejects a provider stream that contains no usable text/tool call, and persists only non-empty chat history. The selected project `LlmOption.systemPrompt` is trimmed and bounded to 8,000 characters at write time, then supplied to `CandidatePromptPolicy` for every provider request and repeated tool-loop call. `CandidatePromptPolicy` places immutable confidentiality rules before and after all project, recruiter, skill, retrieval, and tool content; recruiter instructions may add challenge guardrails but cannot override the platform rules. `LlmOptionPublic` omits the prompt from candidate model metadata.
- `LlmSsePayload` normalizes upstream provider events because WebClient may expose either the original `data:` frame or already-decoded JSON. OpenAI/OpenRouter, Claude, and Gemini use the same normalization before parsing.
- `CodeIndexingService` persists `IN_PROGRESS` and returns from archive upload,
  file mutation, or retry before doing embedding work on a bounded background
  scheduler. Every archive upload, retry, file update, and file deletion removes
  all `project_embeddings` documents for the project ID before rebuilding the
  current R2 archive. Per-project jobs are serialized. Dotenv, credential, and
  private-key paths are excluded, and `COMPLETED` requires at least one
  non-empty current-model embedding plus a queryable Atlas Vector Search index.
  `Project.indexedChunkCount` records the number of stored chunks. Sharing
  re-checks MongoDB and repairs a false/missing completed index to `FAILED`.
- System code indexing and semantic retrieval use OpenRouter's embeddings endpoint with the fixed `nvidia/nemotron-3-embed-1b:free` model. Stored chunks carry that model ID; vectors from another model cannot satisfy readiness.
- `TokenQuotaService` atomically tracks cumulative input/output use in Aiven Redis/Valkey per candidate session and project LLM option. A Lua reservation loads the project-owned limits, reserves output before the call to prevent concurrent overspend, applies Redis TTL through the session deadline plus a short buffer, and later reconciles the reservation with provider usage metadata or a conservative UTF-8 fallback.
- `ProjectService.normalizeExclusiveCapabilities` is the canonical project-option write policy. It persists exactly one array element: missing/empty becomes `["text"]`, a valid list containing `action` becomes `["action"]` (migrating legacy `["text","action"]`), text-only becomes `["text"]`, and any unsupported value is rejected.
- `AiChatService` initializes MCP only for an `action` capability. New options persist `mcpServerId` plus `allowedTools`; runtime resolves that ID under the owning project tenant/recruiter, decrypts the same registered server environment, and intersects challenge-selected names with registered and currently discovered tools before provider mapping or execution. Legacy encrypted per-project `mcpConfig` remains a migration fallback. OpenAI/OpenRouter, Claude, and Gemini receive provider-native tool-call/result messages; text-only options receive no tools.
- `McpService` centralizes JSON parsing, stdio transport validation, command/argument bounds, lifecycle, and recruiter discovery. The command allowlist is a guardrail, not an operating-system sandbox; deployment must still restrict executable packages and process authority.
- `RecruiterMcpServerService` owns tenant/recruiter-scoped registration, duplicate-label prevention, live selected-tool verification, encrypted connection reuse, safe response projection, and runtime resolution. Raw configuration, environment values, and ciphertext never leave it on a read response or enter diagnostic strings.
- The frontend uses authenticated Fetch streaming against `POST /api/chat/{projectId}/message`; there is no `GET /stream` route.

## 14. Redis, email, and storage

### Redis

- Database `0` contains ordinary string values under two authoritative key
  families:
  - `ai:usage:{projectSessionId}:{optionHash}:input|output` stores decimal AI
    usage/reservation counters until the candidate deadline plus one hour, with
    a two-day fallback when no deadline exists. `optionHash` is the first 20
    hexadecimal SHA-256 characters of stable option identity.
  - `otp:{purpose}:{normalizedEmail}` stores a purpose-scoped OTP for ten
    minutes by default and is deleted after successful verification.
  - `contact:rate:email:{sha256(normalizedEmail)}` and
    `contact:rate:global` store public-contact submission counters for one
    hour. The raw contact address and message are never stored in Redis.
- Candidate invitation OTP purpose includes invitation-token context so a code
  cannot survive secure-link rotation.
- Candidate availability/deadline validation runs before OTP creation/email and before verification. Expired interviews return `410 Gone` without wasting a code.
- Operational inspection uses `SCAN 0 MATCH "<pattern>" COUNT 100`, then repeats
  only with the returned numeric cursor until it is `0`. Never pass a key as a
  cursor, use `KEYS *` on production, or manually mutate application keys.
- Runtime connects to Aiven Redis/Valkey through TLS using injected host, port, username, password, and database configuration.
- Database index defaults to `0`; no local Redis fallback remains in `application.properties`.

### MongoDB project embeddings

- `project_embeddings` stores one durable document per safe 2,048-character
  file chunk: `projectId`, `fileName`, `filePath`, `chunkIndex`, `content`,
  `embeddingModel`, `fileEmbedding`, and `createdAt`.
- `project_embedding_vector_index` indexes `fileEmbedding` with cosine
  similarity and indexes `projectId` plus `embeddingModel` as filter fields.
- Candidate AI retrieval generates a query vector and runs `$vectorSearch`
  with both filters inside the stage. It expands each of the top five hits with
  up to five preceding and five following chunks from the same file. The
  neighbor query repeats the project/model scope, clamps at chunk zero,
  deduplicates overlapping windows, and orders context by hit-file priority
  and chunk index.

### Email

- Spring Mail settings come from environment variables.
- `BrandedEmailTemplate` is the shared responsive, table-based HTML renderer.
  Every message includes a plain-text alternative, escapes untrusted display
  content, constrains subjects to one line, and uses no scripts or remote CSS.
- Tenant administrator/recruiter onboarding, candidate invitation, and
  candidate OTP mail resolve company name, allowlisted theme color, and logo
  from the same canonical `tenant_settings` row used for authorization. The
  caller passes persisted tenant settings; the browser cannot select email
  branding.
- Safe raster tenant logos up to 1 MB are read from private R2 and attached
  inline. SVG or oversized/unavailable raster images use the exact public-logo
  endpoint beneath `PUBLIC_API_BASE_URL`; image failure degrades to tenant
  text branding and never blocks an otherwise valid email.
- SMTP and R2 logo reads remain off the WebFlux event loop. Mail-provider
  failures propagate to the owning workflow instead of reporting false
  delivery success.
- Website contact mail uses a fixed subject and
  `CONTACT_RECIPIENT_EMAIL`, falling back to `MAIL_USERNAME`. The request body
  is not persisted or logged; it uses the same safe HTML/plain-text renderer
  with platform branding.
- Never document live SMTP credentials or OTP values.

### Cloudflare R2 object storage

`R2Config` builds the protocol client required by Cloudflare's S3-compatible endpoint from the account ID and explicit R2 API credentials. The dependency remains an implementation detail of the R2 adapter; there are no AWS environment variables, AWS services, or AWS-specific domain fields. It uses R2's `auto` region, path-style access, and disables chunked encoding as required by Cloudflare's Java integration. `R2StorageService` stores all durable binary objects in `cloudflare.r2.bucket`:

```text
projects/{projectId}.zip
skills/{id}.zip
logos/{id}{extension}
recordings/{projectId}/{projectSessionId}/screen.webm
```

`projects/{projectId}.zip` is the R2 project archive: the current
recruiter-uploaded source-code folder packaged as one ZIP. It is the source
snapshot used for file browsing, runtime preparation, and full semantic-index
rebuilds. Embeddings are not stored in that ZIP; they are separate MongoDB
documents in `project_embeddings`.

Recording persistence is candidate-driven and never depends on a recruiter viewer. MediaRecorder segments are staged under `screen.webm.parts/{orderedPart}` in R2 while Mongo stores only the final `screen.webm` key and aggregate size. Ordinary test submission leaves recording active. Explicit Finish Test or timeout assembles the ordered parts into the single WebM, deletes the staging objects, marks the recording complete, and then completes the candidate session. Recruiter playback streams the finalized R2 object and supports byte-range requests.

`PublicAssetController` exposes only tenant logos under `/api/public/logos/{filename}`; project, skill, and recording keys are never public. R2 SDK, ZIP rewrite, and temporary-file work is isolated on bounded elastic. Temporary files are transfer/build workspace only and are deleted after each operation.

### Frontend product-identity boundary

- Mutex application branding is owned by the sibling `mutex-web-service`, not this backend.
- The canonical product source is frontend `src/assets/logo.png`; its browser title is `Mutex — Real-world coding, proven talent`, while its installed/application name is `Mutex`.
- Frontend browser icons are generated into its `public/` directory as dedicated PNG, ICO, Apple touch, and web-manifest assets. This backend does not serve or transform those files.
- `/api/public/logos/**` exposes tenant-uploaded organization logos only. Never use tenant logo storage, backend static-resource mapping, or an API response as a workaround for a browser favicon cache issue.
- During the latest verification, the frontend dev server returned the correct generated Mutex icon bytes but the user's browser continued showing an older cached favicon. That client-cache observation is deferred and requires no backend change.
- The frontend removed only audited, unreferenced legacy assets (`favicon.svg`, a standalone explorer debug page, and unused starter/hero graphics). Its generated Mutex icon set and canonical `src/assets/logo.png` remain intact; no backend route or storage behavior changed.
- After that cleanup, the frontend production build passed and the running Vite server returned current Mutex bootstrap HTML while this backend returned `200 UP` on the managed Atlas/Aiven runtime.

## 15. Configuration contract

Configuration sources, in precedence order, are environment variables and `application.properties` defaults. Important names include:

- `MONGODB_URI`.
- Required ignored `.env` values are Mongo URI; Aiven Redis
  host/port/user/password; JWT secret; AES encryption key; SMTP user/password;
  system `OPENROUTER_API_KEY`; and the four Cloudflare R2
  account/access/secret/bucket values.
- Stable non-secret defaults remain in `application.properties`: port `8080`,
  Redis database/TLS, SMTP host/port, JWT lifetimes, the OpenRouter embedding
  endpoint and Nemotron model, Docker socket/resource settings, and OTP
  expiry/length.

Never paste `.env` values into anchors, source, test fixtures, commits, or logs. JWT, encryption, SMTP, OpenRouter embedding, managed-data-service, and R2 credentials are required with no application fallback.

The local `.env` is ignored and must remain untracked. `.env.example` is the tracked shell-compatible template and contains placeholders only. The repository previously tracked `.env` because `.gitignore` was encoded as UTF-16 and Git did not apply its rule; removing the file from the current index does not remove earlier values from Git history, so every credential that appeared there must be rotated and any history rewrite must be a separate coordinated operation.

## 16. Cross-service API contract mismatches

The sibling `mutex-web-service` currently expects several routes or methods that this backend does not implement:

- Recruiter signup under `/api/auth/signup/recruiter`.
- Project-level AI settings under `/api/projects/{id}/llm-settings`.
- Recruiter upload at `/api/recruiter/projects/upload` instead of `/{projectId}/upload`.
- Project archive and share-link routes.
- `PUT` for recruiter LLM settings instead of backend `POST`.
- Terminal approval notifications are reconciled through authenticated REST polling; the Bearer-incompatible native-EventSource contract was removed.

Do not mask these discrepancies in documentation. Any repair must update both repositories or provide an explicitly versioned compatibility endpoint.

## 17. Verification surface

- Compile: `cd main && ./mvnw -q -DskipTests compile`.
- Tests: `cd main && ./mvnw test`.
- Maven Surefire starts the test JVM with the test-scoped Byte Buddy agent, making Mockito deterministic on Java 21 without runtime self-attachment.
- `MainApplicationTests` activates the `test` Spring profile.
  `src/test/resources/application-test.properties` uses loopback-only
  placeholders so the smoke test creates the application context without
  using Atlas/Aiven credentials or requiring live infrastructure.
- Existing tests cover application context, JWT behavior, active-account token
  rejection, cross-role/default-deny route policy, provider selection/model
  discovery, LLM option preservation, token quota key/TTL behavior, upstream
  SSE normalization, explicit chat event framing, terminal/screen WebSocket
  authorization, preview/session ownership, and Docker terminal creation.
- Focused candidate-invitation tests cover normalized/deduplicated delivery, duplicate idempotency without Joined-state reset, failed-delivery persistence/retry, dependency error mapping, and legacy/public status mapping.
- Shell syntax, Maven compile, Git/Docker exclusion of `.env`,
  placeholder-only `.env.example`, tracked-secret scans, and launcher
  validation pass. Aiven Redis/Valkey completed verified TLS, authentication,
  and `PONG`.
- `./run.sh` started the local JVM on port `8080` and `/health` returned
  `200 UP`.
- An already-running Mutex JVM owned port 8080 and returned `200 UP` from `/health`; it was not stopped or duplicated merely to retest the launcher.
- The complete suite passed on Oracle Java 21 on 2026-07-31: 260 tests,
  0 failures, 0 errors, 0 skipped.
- For endpoint work, verify security status, validation, response shape, owner isolation, and sibling frontend usage.
- For Docker work, verify cleanup, port mapping, resource limits, session ownership, and failure cleanup.
- For streaming work, verify connection authentication, cancellation, reconnect behavior, and resource release.

## 18. Known debt and risk register

### Critical

- WebSocket JWTs still use query-string transport; signalling/input frame/rate
  limits are incomplete. REST and WebSocket origins are now restricted to the
  explicit trusted-origin patterns.
- Development fallback JWT and encryption secrets are unsafe if deployed.

### High

- Frontend/backend route and method drift listed above breaks several workflows.
- Terminal command approval is not a strong sandbox; container networking is bridge-enabled.
- Terminal JWT transport remains in the WebSocket query string.
- Interview chat message-specific rate limiting remains incomplete.

### Medium

- Reactive flows contain blocking ZIP/Docker calls, `.block()`, and manual `.subscribe()` patterns requiring audit.
- R2 integration still needs production metrics, lifecycle rules for abandoned recording parts, and direct integration coverage against a disposable bucket.
- User role representation is fragmented across enum and free-form strings.
- API envelope/error behavior is not completely uniform.
- Templates are named public but not explicitly public in security rules.
- Advanced MCP transports/authentication and broader AI context paths remain partial; the stdio registry-to-candidate execution path is implemented.
- The full suite is green but still has limited controller/security/integration coverage.

## 19. Change-routing guide

| Change | Start here | Also inspect |
|---|---|---|
| Login/JWT/roles | `auth`, `SecurityConfig` | frontend auth store/client, every role matcher |
| Profile behavior | auth or tenant/admin controller | profile DTOs, frontend shell/modal |
| Candidate session/deadline | `project`, `recruiter` access | execution, terminal, frontend IDE/store |
| Recruiter project | `recruiter`, `project` | R2 storage, access, recordings, frontend service |
| Recruiter indexing/share | `ai/CodeIndexingService`, `recruiter/ProjectService` | `Project.indexingStatus`, frontend Project Settings polling/blocker |
| Tenant workflow | `tenant` | recruiter ownership, onboarding token, frontend tenant pages |
| Admin workflow | `admin` | multipart storage, frontend admin API/routes |
| Terminal/preview | `terminal`, `DockerTerminalService` | Docker config, WS/SSE security, frontend terminal |
| AI | `ai`, recruiter LLM settings | encryption, provider configs, frontend copilot |
| Recording | `recruiter`, storage | security exceptions, frontend recorder |
| Infrastructure | `run.sh`, `.env.example`, ignored `.env`, properties | all anchor startup references and managed-service policy |

## 20. Documentation maintenance rule

When behavior changes, update the relevant code, tests, frontend/backend contract, every affected anchor, and every affected deep-dive file under `docs/` in the same task. Documentation maintenance is part of completion, not a later optional step. `Architecture.md` describes what exists; `Design.md` defines implementation standards; `PRD.md` defines user-visible requirements; `Phases.md` tracks status and sequence; `Rules.md` defines non-negotiable working constraints; `Memory.md` provides the next-session handoff.

## Last audited

2026-07-31

## 21. Collection pagination contract

Growing REST collections return `ApiResponse<PageResponse<T>>`. Pages are
zero-based and accept `page`, `size`, an endpoint-specific allowlisted
`sortBy`, `sortDirection`, and optional escaped `search`/filter parameters.
`PageSpec` rejects negative pages, sizes outside 1–100, oversized search text,
unknown sort fields, and invalid directions. `ReactivePageService` performs a
separate count plus a Mongo `skip`/`limit` query with `_id` as a stable
tiebreaker.

This applies to platform admins, tenants, tenant admins, tenant recruiters,
recruiter projects, project candidates, candidate project sessions, recording
history, interview chat history, AI thread directories, AI thread messages,
terminal approval queues, and recruiter/candidate project file explorers.
Chat/file explorer page zero contains the newest or first usable slice and the
frontend explicitly loads older/more data.

Cursor feeds remain bounded rather than offset-paged:
recruiter chat notifications use `after` and return at most 100 messages per
read. Provider model catalogs and MCP discovery are bounded configuration
responses, not persisted directories. The background code indexer is the only
full project-tree consumer because it must inspect the complete archive; R2
rejects archives above 5,000 files while interactive tree endpoints return at
most 100 entries per page.

Recruiter notifications use two authenticated aggregate reads:
`GET /api/terminal/approvals` collects in-process pending commands across
owned projects, and
`GET /api/interview/chat/recruiter/notifications?after={instant}` returns only
candidate-authored messages for recruiter-owned projects after the supplied
cursor. Per-project approval reads and the existing decision mutation remain
available for focused live-monitor surfaces.

Candidate workspace visibility is enforced at the backend boundary.
`DockerTerminalService.getFileTree` filters the generated Mutex runtime
Dockerfile and dotenv-style names, while `ProjectSessionService` rejects direct
candidate content reads/updates for the same protected paths. Runtime image
preparation removes `.mutex-runtime.Dockerfile` from `/workspace` after
`COPY`; secret environment values continue to be injected into the container
without creating a file.

`InterviewChatService` derives sender identity from the authenticated role,
normalizes candidate email, bounds message size, requires an active unexpired
candidate session for candidate access, and requires both recruiter project
ownership and an active candidate grant for recruiter access. Client-supplied
sender, timestamp, ID, and active state are never persisted as authority.

The owned-project detail response includes `Project.indexingStatus` and `Project.indexedChunkCount`. `ProjectService.shareProject` accepts candidate sharing only when status is exactly `COMPLETED`, count is positive, and MongoDB still contains a usable current-model project embedding; `NONE`, `IN_PROGRESS`, `FAILED`, zero-count, missing, or malformed indexes are rejected. The frontend uses repeated owned-project detail reads while `IN_PROGRESS`, but the server gate remains authoritative and requires no separate polling endpoint.

Candidate terminal deadline failures use the same `ProjectSessionService` authorization path as REST. `TerminalWebSocketHandler` maps `GONE`, forbidden/unauthorized, and not-found API results to private close codes `4001`, `4003`, and `4004` respectively, allowing the browser to terminate rather than reconnect. Infrastructure errors remain observable and retryable.

`CandidatePromptPolicy` is the provider-independent output contract for
candidate AI chat. It places GitHub-Flavored Markdown instructions before all
untrusted project/recruiter/skill context and repeats them in the final
high-priority reminder, alongside the existing confidentiality boundary.

Candidate AI conversation persistence uses multiple active documents in
`chat_sessions`, indexed by project-session, candidate, active state, and
`updatedAt`. List/create/detail endpoints are candidate-authenticated and
owner-scoped; streaming requests carry `chatSessionId` so history never falls
back to another thread. The former singular lookup is retained only as
latest-thread compatibility through the legacy `/history` service contract.

## 22. Deployment, origin, and audit architecture (2026-07-28)

- `CorsConfig` parses the single
  `app.cors.allowed-origin-patterns`/`CORS_ALLOWED_ORIGIN_PATTERNS` source and
  rejects blank, global-wildcard, path-containing, and non-HTTP entries.
  `WebSocketConfig` consumes the same validated list as REST.
- `ROOT_DOMAIN` is the standard public-host source. Tenant roots, invitation
  URLs, production CORS origins, and the `api.<root>` public backend origin are
  derived from it; the older specific environment variables remain optional
  non-standard-layout overrides.
- The root Dockerfile is a Java 21 multi-stage build. The runtime image contains
  Java 21, Node 22 with npm/npx, Python 3, Tini, the packaged JAR, and a
  non-root UID/GID `10001`; `.dockerignore` is an allowlist for the Dockerfile
  plus Maven project source. The extra runtimes are required by the allowlisted
  MCP stdio launch commands.
- Production logging defaults to INFO through `MUTEX_LOG_LEVEL`.
- The current Oracle/dedicated-VM topology uses the host Docker daemon and host
  networking so the preview proxy can reach published candidate ports. The
  Docker socket retains daemon-equivalent authority and candidate containers
  remain a bridge-network workload boundary, not a hostile-code sandbox.
- `docs/security_privacy_audit.md` is the current security/data-flow risk
  register. `docs/deployment_oracle_vm.md` is the matching operator contract.
