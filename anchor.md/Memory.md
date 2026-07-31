# Backend Working Memory and Future Handoff

This is the first file to read when beginning work in `mutex-backend-service`. It preserves the current operating context, recent decisions, verified behavior, unresolved risks, and the exact checks a future session should perform. It contains no secret values.

## 1. Mandatory startup routine for every future task

1. Read all six files in `anchor.md/`: `Memory.md`, `Rules.md`, `Architecture.md`, `Design.md`, `PRD.md`, and `Phases.md`.
2. Read `/Users/ronit/Startup/Mutex/.agents/AGENTS.md` for workspace-level instructions.
3. Read the sibling frontend anchors when an API, role, profile, route, streaming channel, Docker workflow, or visual state is involved.
4. Run `git status --short` in both repositories before editing. Preserve unrelated user changes.
5. Inspect the actual code being changed; anchors are a map, not a substitute for source verification.
6. Search frontend consumers before modifying any public backend contract.
7. Do not read out or copy `.env` secret values into output, docs, tests, or source.
8. Use `./run.sh` for the normal local backend workflow unless the task is a focused compile/test.

## 2. Current repository and runtime snapshot

- Repository: `/Users/ronit/Startup/Mutex/mutex-backend-service`.
- Application: `main/`, Java 21, Spring Boot 3.3.5 WebFlux.
- Default port: `8080`.
- Canonical startup: service-root `./run.sh`.
- Backend runs locally on the laptop.
- MongoDB is external and requires `MONGODB_URI`.
- Redis/Valkey must be an external Aiven TLS endpoint with injected username/password; database defaults to `0`.
- Kafka was removed completely. The backend has no Kafka dependencies,
  configuration, producers, consumers, topic names, `spring.kafka.*`
  properties, or `KAFKA_*` environment variables. Do not recreate the former
  terminal/output/OTP/recording/execution topics.
- On 2026-07-28, an authenticated Aiven Kafka admin check confirmed that
  `terminal.output`, `otp.email`, `recording.chunk`, `code.execution`, and
  `execution.result` are absent from the remote broker. The temporary CA file
  used for that one-time verification was deleted immediately.
- The local JVM needs Docker socket access because terminal/test execution creates dynamic containers.
- No local dependency-service container is part of `./run.sh` or Spring startup.
- If port 8080 is occupied, inspect the listener and stop only the identified stale Mutex backend process. Do not edit the server port as a workaround.

## 3. Why `run.sh` exists and what must remain true

One command starts the backend on the laptop and connects to managed Atlas,
Aiven Valkey, and R2 services; dependency services do not run in local
containers.

`run.sh` currently:

- resolves its own directory, so it is safe from other working directories;
- uses `set -a` to source and export the trusted shell-compatible root `.env`;
- sources and exports only the ignored `.env`, which is the single source for all local Atlas/Aiven runtime values;
- validates required configuration names without displaying values;
- rejects localhost/container Redis endpoints;
- requires Redis TLS;
- performs no Docker Compose or dependency-container action;
- runs `./mvnw spring-boot:run` from `main/` as a foreground child.

Do not restore repository dependency-service Compose files or Spring Boot
Compose integration unless the user explicitly reverses the managed-service
decision. Dynamic IDE execution containers remain separate and still use
Docker Java.

## 4. Current delivered capability map

### Authentication and identity

- Recruiter login.
- Tenant-admin login.
- Candidate OTP issuance/login restricted to active, usable recruiter invitations; an already-started expired invitation is rejected before OTP creation/email and before verification.
- JWT Bearer authentication through a custom WebFlux filter.
- Role-based route matchers for admin, tenant admin, recruiter, and candidate domains.
- Current-profile reads.
- Display-name updates for recruiter through `/api/auth/me` and tenant admin through `/api/tenant-admin/me`.
- Admin-user management and admin profile retrieval.

### Candidate experience

- Invitation-only project-session creation/resume and listing.
- Candidate-owned session detail, file read/write, tree, ZIP download, timer persistence, and submit.
- Fixed deadline is initially calculated from `ProjectAccess.startedAt + Project.estimatedMinutes` and then persisted authoritatively as the same-invitation `ProjectSession.expiresAt`.
- Test execution endpoint.
- Docker-backed terminal and preview foundations.
- AI chat history/message/index foundations.

### Recruiter experience

- Owned project creation, generation, listing, detail, update, deletion.
- Existing-project ZIP upload and archive file editing.
- Test-case update/delete.
- Candidate sharing/access list/revocation.
- Candidate invitations normalize/deduplicate email, persist delivery state, return sanitized access status rows, retry delivery failure, and treat existing active Invited/Joined access idempotently without resetting verification or start time.
- Provider model fetch and per-candidate/project LLM settings.
- First-class OpenRouter model discovery and OpenAI-compatible streaming runtime. OpenRouter model IDs/context metadata come from the official models API, and project create/update now persists `llmOptions` while encrypting new keys and preserving previously stored encrypted credential material on unrelated edits.
- Recording upload/view/list/finalization endpoints.
- Terminal approval notifications and interview chat foundations.

### Tenant and platform administration

- Tenant self-profile, recruiter list/create/delete, and onboarding completion.
- Platform-admin login and admin-user CRUD.
- Platform tenant-admin onboarding/updates, including the required individual
  admin display name and selected existing tenant ID. Organization
  company/logo/theme CRUD is independent in the platform Tenants API.
- Platform admins cannot manage recruiters. The enforced delegation chain is platform admin → tenant admin → recruiter → invited candidate.
- Platform admins no longer create, publish, or maintain coding projects.
- Tenant company name, logo, and allowlisted theme are authoritative in the
  unique `tenant_settings` document whose `_id` is the tenant ID. `TenantUser`
  is an individual tenant-admin account and stores that `_id` as `tenantId`;
  multiple tenant admins can share one organization without duplicating
  branding. Recruiter and tenant-admin login/profile resolve the shared brand
  by tenant ID, and Organization settings can update only those three shared
  fields.
- Each tenant settings row now owns one unique DNS-label `subdomain`.
  The apex domain serves only public marketing, while
  `<subdomain>.<root-domain>` serves tenant login, onboarding, invitations, and
  workspaces. The backend resolves the trusted Origin/Host and requires it to
  match JWT and persisted tenant scope on HTTP, terminal, and screen
  transports; browser payloads do not choose tenant IDs.
- On 2026-07-29, tenant isolation was extended from account authentication to
  all tenant-owned durable resources. `projects`, invitations, candidate
  sessions, embeddings, prepared images, terminal sessions, recordings, AI
  threads, and interview chat now persist `tenantId`; request-path repository
  reads include tenant scope and verify parent-resource tenant consistency.
  The central filter requires subdomain-resolved tenant = JWT tenant =
  persisted account/access tenant before attaching `TenantRequestScope` or
  `CandidateRequestScope`. Platform `admin_users` remain intentionally global.
- The configured `mutex_qa` data was transactionally normalized to the
  canonical FPE tenant settings `_id` and unique `fpe` subdomain. A
  post-migration audit found zero missing/unknown tenant IDs, zero
  parent/child tenant mismatches, no duplicate/missing subdomains, no obsolete
  `tenant_settings.tenantId`, and the required tenant-compound identity and
  embedding indexes. Do not turn this environment fact into a production
  bootstrap assumption.
- Tenant-admin Organization settings update the same three fields through
  authenticated tenant-derived multipart `/api/tenant-admin/branding`.
  Tenant recruiter creation accepts only name/email, stores no initial
  password, remains pending until the emailed `/recruiter/onboard` link sets
  the recruiter-chosen password, and then becomes verified.
- `tenant_settings` also owns `number_of_admins` and `is_tenant_active`.
  Platform-created tenants start inactive with zero administrators; assigning
  tenant admins updates the same record's count, and the first successful
  tenant-admin login enables it. Platform status
  changes apply to every tenant admin/recruiter/candidate, are rechecked on each
  JWT request, and are not undone by a later login. Invitation preflight/OTP
  and terminal/screen WebSockets enforce the same setting. Soft-removing the
  last active tenant admin sets the count to zero and deactivates the tenant.
- Compatibility for tenant settings created during the former two-ID defect is
  read-only: an old `tenant_settings.tenantId` can be resolved when `_id`
  lookup misses. Loading platform tenant administrators immediately rewrites
  every tenant-admin and recruiter reference for that organization to the
  canonical settings `_id`. The same load reconciles active-admin counts and
  restores a pending tenant when it already has a verified active
  administrator, while preserving deliberate platform deactivation. New
  settings never write the obsolete field.
- Platform administrators may reassign a tenant-admin account through the
  searchable tenant selector. The backend validates the destination `_id`,
  recounts both tenants, deactivates an empty source, and activates a pending
  destination only for an already verified administrator. Recruiter
  membership and shared branding are not moved.
- On 2026-07-28, tenant revocation was centralized through
  `TenantAccessService` and `JwtAuthFilter`. Candidate tokens are now scoped to
  tenant/project/access, inactive tenants return stable
  `TENANT_INACTIVE`, and terminal/screen sockets close with `4008`.

### Infrastructure/integrations

- Reactive MongoDB and Redis.
- OTP and code-index data in Redis.
- Spring Mail.
- Cloudflare R2 project/skill/logo/recording storage.
- Docker Java container lifecycle.
- OpenAI/Claude/Gemini adapter structure and MCP foundation.
- `OpenRouterApi` is a named OpenAI-compatible adapter using `https://openrouter.ai/api/v1` and `X-OpenRouter-Title: Mutex`; `LlmApiFactory` also recognizes the frontend's `google` and `anthropic` provider names instead of incorrectly falling through to OpenAI.
- Candidate AI allowances are now enforced at runtime. Each persisted `LlmOption` carries separate cumulative `inputTokenLimit` and `outputTokenLimit` values; candidate-session creation snapshots those original database values. `TokenQuotaService` uses atomic Redis reservations keyed by candidate project-session and option, expires them after the interview deadline buffer, conservatively preflights input, reserves remaining output, passes the reserved output limit into the provider request, and reconciles to provider-reported usage where available.
- AI capability semantics are strict and exclusive: every write normalizes to exactly `["text"]` or `["action"]`. Missing/legacy capabilities default to text-only; a legacy list containing both becomes Action Model because Action includes normal text responses. MCP is never initialized and no tool schemas are sent unless `action` is selected. New Action options carry `mcpServerId` and `allowedTools`; runtime resolves the active server under the owning project tenant/recruiter and advertises only the intersection of registered, challenge-selected, and currently discovered tools.
- Raw MCP JSON can contain environment credentials, so it is write-only and encrypted at rest. `recruiter_mcp_servers` stores one encrypted connection per recruiter/tenant registration and safe selected-tool metadata; challenges reference it by ID without duplicating or re-requesting the environment. Sanitized reads never return raw configuration/ciphertext. Legacy per-project encrypted MCP material remains a runtime migration fallback.
- Recruiter AI configuration supports authenticated initial discovery at `POST /api/recruiter/llm/tools/discover`, MCP registry CRUD/saved rediscovery at `/api/recruiter/mcp-servers`, and owned-project skills ZIP upload at `POST /api/recruiter/projects/{projectId}/skills/upload`.
- REST, SSE, terminal WebSocket, screen/WebRTC signalling relay, and preview proxy transports.

## 5. Recent work and decisions to preserve

- OpenRouter was added end to end on 2026-07-24: authenticated live model discovery, fixed official provider endpoint, real frontend connection testing, runtime streaming adapter, encrypted provider/model project persistence, and focused adapter/parser/key-preservation tests. No OpenRouter credential was added to source, examples, or documentation.
- OpenRouter model discovery was hardened on 2026-07-24 after a live `WebClientResponseException`: the catalog-only client now permits up to 8 MiB, consumes non-success responses exactly once, and maps provider statuses to safe `ApiException` responses. Upstream 401 is returned locally as a 400 settings error so the frontend does not mistake a rejected provider key for an expired Mutex session; 429 remains rate-limit feedback and provider/transport failures return 502.
- Verification for that hardening: backend compilation plus `LlmModelFetchServiceTest`, `LlmApiFactoryTest`, and `ProjectServiceLlmOptionsTest` pass. The next live diagnostic, if OpenRouter still refuses a supplied key, is the explicit status-specific message rather than a generic stack trace.
- A later 2026-07-24 incident showed simultaneous Atlas monitor read timeouts followed by an OpenRouter `WebClientRequestException`; Atlas reconnected automatically within about one second. Direct laptop checks afterward returned OpenRouter HTTP 200 in about 0.25 seconds and reached all three Atlas nodes, confirming a transient outbound-network interruption rather than a key/endpoint defect. OpenRouter catalog GET now retries exactly once after 500 ms, and its focused test proves first-attempt transport failure followed by success.
- On 2026-07-24, the former single display-only token setting was replaced by database-backed input/output candidate allowances and Redis runtime accounting. OpenAI/OpenRouter, Claude, and Gemini now receive the candidate's remaining output allowance instead of a hard-coded `2048`; streaming usage metadata is collected when the provider supplies it. Tool calls use provider-correct OpenAI, Claude, and Gemini follow-up message shapes.
- On 2026-07-25, `ProjectService.normalizeExclusiveCapabilities` made Text Generation and Action Model mutually exclusive at the project `LlmOption` write boundary. Missing/empty state becomes `["text"]`, any valid list containing `action` becomes `["action"]`, and unsupported values are rejected. Focused tests cover text, action, legacy dual-mode migration, defaults, and invalid input.
- On 2026-07-25, the candidate invitation lifecycle was corrected end to end. `ProjectService.shareProject` now normalizes and deduplicates emails, returns persistent sanitized access rows, preserves active Invited/Joined records without resending or resetting candidate state, retries `DELIVERY_FAILED`, and tracks pending/sent timestamps. Mail exceptions are no longer swallowed and email bodies/OTPs are no longer logged. Candidate OTP/login uses the same normalized email identity. Focused lifecycle/status tests pass.
- On 2026-07-25, project-ID/email candidate entry was replaced by unique per-access invitation links. `InvitationTokenService` generates 32 random bytes and persists only a SHA-256 hash on `ProjectAccess`; invitation email contains the raw URL token once. Start-test/verify APIs accept token (and OTP) only, resolve email/project server-side, scope Redis OTP purpose to the hash, rotate on delivery retry, and return mapped project ID after verification. The frontend has no candidate email input.
- On 2026-07-25, the post-OTP candidate-session failure was fixed. `ProjectSessionRepository.findFirstByProjectIdAndUserIdOrderByCreatedAtDesc` had an invalid `status: ?2` predicate despite declaring only project/email parameters, so the first candidate session request failed at runtime. It is now the derived `findFirstByProjectIdAndUserIdAndActiveOrderByCreatedAtDesc(projectId, userId, 1)` lookup, and `ProjectSessionServiceTest` covers invited + OTP-verified session creation.
- On 2026-07-25, stale candidate authentication across invitation links was corrected. Candidate JWT validity no longer implies project-link verification: unverified active access returns stable code `CANDIDATE_VERIFICATION_REQUIRED` through the normal API envelope, and the frontend uses it to clear the stale candidate identity and restart this invitation's OTP flow. Focused service and exception-handler tests cover the contract.
- On 2026-07-25, expired candidate links were moved ahead of OTP work. `AuthService` now validates the invitation, active project, configured duration, and an already-started fixed deadline before both OTP issuance and verification. Expired/unavailable links return `410 Gone`, OTP delivery/verification is not called, and session expiry uses the same gone response. Focused tests prove no OTP is generated or consumed after expiry.
- On 2026-07-27, candidate OTP re-entry was aligned with the session authority: a matching project/email/invitation-start session uses its persisted `expiresAt` before the fallback access-start calculation. This prevents mutable project duration or a restored future session from being contradicted by the invitation check; submitted/completed sessions still return `410 Gone`.
- On 2026-07-25, candidate entry moved from project-ID/email input to per-access secure links. Only a SHA-256 invitation-token hash is stored; Start test resolves the mapped email/project and sends OTP without accepting either identity from the browser. Pre-token unjoined rows report `LINK_UPDATE_REQUIRED` and are upgraded only by the recruiter’s explicit secure-link resend.
- On 2026-07-25, recruiter candidate access rows gained server-authoritative `completedAt`. As refined on 2026-07-31, this field is terminal Finish Test/deadline completion time; ordinary submissions instead populate separate latest-result metrics while the attempt remains active. Focused DTO/controller tests cover the contract.
- On 2026-07-25, candidate recording was made independent of recruiter viewing. Candidate-authorized unique chunks persist continuously and in-progress recordings with chunks are recruiter-visible. As refined on 2026-07-31, ordinary Submit runs tests and stores latest metrics without finalizing recording; Finish Test or timeout owns recording/runtime finalization and terminal state. Upload/complete routes require a matching candidate JWT and active OTP-verified project access.
- On 2026-07-25, `ProjectAccessResponse` gained effective `sessionStatus` alongside historical `completedAt`; a stored active session past `expiresAt` is returned as expired. On 2026-07-26, duplicate/history resolution was tightened, `screenLive` was added from the actual authorized sender-channel registry, and an inconsistent `EXPIRED` row with a future deadline is restored to `ACTIVE` during candidate resume/read or sender authorization. This fixes the observed state where a candidate uploaded a new in-progress recording while live signalling was rejected and the recruiter opened old footage.
- On 2026-07-26, timer zero became an explicit completion lifecycle. The candidate flushes capture and calls `POST /api/candidate/projects/{sessionId}/timeout`; the backend idempotently finalizes recording, stops/removes the session containers, and persists `SUBMITTED` with `submittedAt` equal to the fixed deadline, so recruiters see Completed. A 30-second atomic scheduler remains the abandoned/offline fallback and persists those uncompleted elapsed sessions as Expired.
- On 2026-07-26, candidate AI chat stopped silently completing with an empty SSE response. Provider adapters now normalize both raw `data:` frames and WebClient-decoded JSON, the controller emits explicit named SSE events, and empty/malformed upstream output becomes a controlled `502`-class error. Those events now carry JSON `ChatStreamChunk` objects rather than raw token strings so spaces before streamed words survive SSE framing. Request lifecycle logs include only session/option identifiers. Focused parser/framing tests and the complete suite pass.
- On 2026-07-27, candidate runtime authorization was unified after a manual lowercase `active` test session opened terminal/file access while AI chat, candidate chat, and screen signalling returned `403`. `ProjectSessionService.isActiveAt` now supplies the shared case-insensitive status/future-deadline predicate, candidate metadata reads persist canonical `ACTIVE`, active workspace operations reject ended states, and the frontend renders returned ended metadata instead of mounting terminal/chat. Terminal setup also skips shell attachment when a StrictMode/reload socket has already closed. The full backend suite passes with 116 tests.
- On 2026-07-27, REST authorization became deny-by-default. Public auth routes
  are exact allowlisted operations; execution, preview, terminal, and interview
  chat have explicit role policies; tenant recruiter mutations require
  `TENANT_ADMIN` at both route and handler level; and account JWTs re-check the
  active admin/tenant/recruiter record. Candidate preview always verifies the
  exact owned active session, while screen receivers require an active owning
  recruiter. Candidate preview also strips Mutex credentials before proxying
  to candidate-controlled code and permits only approved application ports.
  The expanded backend suite passes with 200 tests, including exact public-
  route, wrong-role, inactive-account, revoked-access, cross-invitation, and
  WebSocket authorization coverage.
- The local development model runs only the Spring Boot JVM locally and uses
  MongoDB Atlas, Aiven Redis/Valkey, and Cloudflare R2.
- Repository dependency-service Compose definitions and the Spring Boot Compose
  runtime dependency were removed.
- `run.sh` is the canonical launcher: export trusted `.env`, validate external
  Redis TLS configuration without printing values, then run Maven.
- Root `.gitignore` and `.dockerignore` exclude `.env`; tracked-file scans must
  contain no managed-service password or credential-bearing URI.
- A stray standalone Unicode combining mark (`U+0309`) was found on local `.env` line 20 and made Bash report `command not found`. It was removed without changing any assignment, and both `bash -n .env` and a non-printing Bash source/required-key validation now pass. Preserve the valid-assignment-only rule when editing `.env`.
- The repository's `.gitignore` was malformed UTF-16, so Git ignored its apparent `.env` rule and the secret file was tracked. It has been converted to UTF-8, `.env` is removed from the current index but preserved locally, and a placeholder-only `.env.example` now documents the supported keys.
- Historical `.env` revisions remain in Git history. All Mongo, JWT, AWS, OpenAI, mail, encryption, and other credentials that were ever real in that file must be rotated; history rewriting is intentionally not performed as part of a normal launcher change.
- A previous port-8080 conflict was treated correctly as a stale-process issue; configuration was not changed to hide it.
- Profile display-name updates were added to support the frontend account menu/edit-profile modal.
- Public auth routes are enumerated by exact method/path; `/api/auth/me`
  remains authenticated and there is no broad public `/api/auth/**` matcher.
- The security chain is deny-by-default. Explicit role families cover admin,
  tenant admin, recruiter, candidate project/chat/execution/preview, terminal,
  and recruiter-candidate interview chat routes.
- Every REST JWT for `ADMIN`, `TENANT_ADMIN`, or `RECRUITER` is backed by an
  active repository record on each request. Tenant-admin and recruiter tokens
  additionally require current persisted role, verified email, and an active
  tenant. `ONBOARDING` cannot become general Bearer authentication.
- Tenant recruiter APIs are exclusively `TENANT_ADMIN`; platform `ADMIN`
  receives `403`, and recruiter tenant/creator fields come only from the
  authenticated active tenant principal.
- Tenant profile output is sanitized and must never expose `passwordHash`.
- The practice learner account model/repository/DTOs/auth endpoints and public template APIs were removed. Do not restore them without an explicit product reversal.
- `Project.isPublic` and platform-admin project CRUD/generation/upload/test endpoints were removed; only recruiters own assessment projects.
- Candidate sessions now store their invitation start and fixed expiry. Reusing the same invitation resumes the same deadline; a later invitation cannot reuse the earlier session.
- `DockerTerminalService` has no idle-timeout setting or last-activity cleanup. Candidate workspace `TerminalSession.expiresAt` mirrors the fixed project-session deadline; new containers schedule exact-deadline cleanup and the minute job remains a restart/legacy fallback.
- Cleanup backfills pre-change terminal records from candidate access/project duration; non-candidate or orphaned legacy terminal records without a valid deadline are retired.
- The frontend route/API contract changed atomically to `/candidate/project/:id` and `/api/candidate/projects`.
- Anchor files are being converted into detailed durable manuals so future sessions retain implementation, design, and risk context.
- The sibling frontend now uses the descriptive document title `Mutex — Real-world coding, proven talent` and generates its PNG/ICO/touch/manifest icon set only from frontend `src/assets/logo.png`.
- The frontend live server returned byte-verified generated icon files, but the user's target browser continued showing a stale favicon; the user chose to defer further cache investigation.
- Product browser identity is frontend-owned. Do not add backend favicon routes, change backend ports/CORS, or reuse tenant-logo storage to address that client-cache behavior.
- The sibling frontend's five pending deletions were audited as unused legacy/static artifacts, not active product assets. Its production build and live Vite HTML remained current. The historical lint debt noted during that audit has since been fully remediated; current full lint is zero errors and zero warnings.
- Cross-service verification after the frontend cleanup: backend `/health`
  remained `200 UP` on port `8080`, and no backend credential entered the
  frontend repository.

## 6. API facts future work must remember

- Local API base: `http://localhost:8080`.
- Standard auth transport: `Authorization: Bearer <token>`.
- Recruiter, tenant-admin, and platform-admin JWTs default to 30 days through `JWT_ACCOUNT_EXPIRATION_MS`; candidate and onboarding JWTs default to 24 hours through separate limited-token settings.
- The frontend persists the corresponding account session with an explicit expiry, redirects valid sessions away from login, and routes authenticated Mutex logos to role home. Existing signed tokens cannot be extended; the new lifetime applies when a token is issued after backend restart.
- AI streaming is `POST /api/chat/{projectId}/message` with SSE, not `GET /stream`.
- Recruiter ZIP upload requires an existing ID: `POST /api/recruiter/projects/{projectId}/upload`.
- Recruiter LLM-setting save uses `POST /api/recruiter/projects/{projectId}/settings/llm/{email}`.
- There is no recruiter-signup endpoint under `/api/auth/signup/recruiter`.
- There is no backend implementation for the frontend's current archive/share-link/project-level-LLM-settings helpers.
- Recruiter command requests are read through owner-scoped `GET /api/terminal/approvals/{projectId}` and decided through `POST /api/terminal/{sessionId}/approve-command`; the retired terminal-notification SSE route is no longer part of the contract.
- Candidate session APIs are under `/api/candidate/projects`; no `/api/templates` or `/api/practice` product API remains.
- Recording upload/complete routes have narrow `CANDIDATE` matcher exceptions
  before the recruiter wildcard and still verify candidate identity/session.

## 7. Persistence facts future work must remember

- Main collections: `admin_users`, `recruiter_users`, `tenant_users`,
  `tenant_settings`, `projects`, `project_sessions`, `terminal_sessions`,
  `project_access`, `project_images`, `video_recordings`, `chat_sessions`, and
  interview chats.
- Soft deletion/filtering commonly uses integer `active`.
- Recruiter ownership is `Project.ownerId`.
- Tenant membership is `TenantUser.tenantId` and `RecruiterUser.tenantId`;
  shared organization settings are selected by that tenant ID.
- `admin_users`, `tenant_users`, and `recruiter_users` all store
  `email_verified` and `phone_verified`. Both default false; token-bound email
  onboarding sets only email verification. A read compatibility adapter
  preserves former camel-case verification values until those documents are
  naturally rewritten.
- Phone verification is intentionally deferred future scope as of 2026-07-28.
  Keep the stored field for the later workflow, but do not prioritize SMS/OTP
  implementation or reject current users because it is false.
- Candidate session ownership is `ProjectSession.candidateEmail`, which equals the verified candidate email.
- Docker/container data belongs in `TerminalSession`, not `ProjectSession`.
- `ProjectSession` holds only candidate-attempt state: project reference,
  candidate email, timer/status, `accessStartedAt`, fixed `expiresAt`, terminal
  completion time, and latest ordinary-submission timestamp/passed/total/
  elapsed metrics. Tests, Dockerfile/archive details, and LLM options remain
  in `Project`.
- `projectArchiveKey` and `skillArchiveKey` are the canonical Cloudflare R2 object-key fields. The old S3-named fields were removed atomically from backend and frontend after the development database cleanup.
- Project `LlmOption` API keys are stored encrypted. Raw and encrypted
  credential fields are excluded from normal project HTTP JSON and diagnostic
  strings. `AiChatService` decrypts a short-lived runtime copy, while the
  dedicated recruiter edit endpoint decrypts one requested option only after
  project ownership is verified. No candidate-specific settings collection
  exists.
- Recruiter project serialization now includes read-only
  `credentialConfigured` and `toolConnectionConfigured` booleans for editing
  existing LLM options. The encrypted values remain excluded, and blank
  update fields preserve them only when the option ID matches.
- Recruiter AI-model Edit now uses
  `GET /api/recruiter/projects/{projectId}/llm-options/{optionId}/credential`.
  The controller is recruiter-only and `ProjectService` rejects any owner ID
  mismatch before decrypting or returning the actual API key.

## 8. Docker/session facts future work must remember

- Execution containers use `/workspace`, TTY, attached streams, bridge network, memory limit, CPU quota, and random host mappings for ports 3000, 5173, 8080, and 4200.
- Recruiter final Save builds immutable versioned project images before candidate use. Wizard navigation, ordinary draft persistence, activation selection, upload, file mutation, and index retry do not invoke Docker. Source/archive, Dockerfile-path, and container-environment changes mark runtime readiness stale; metadata and LLM-option autosaves preserve an existing READY mapping. Mongo collection `project_images` stores BUILDING/READY/FAILED/RETIRED artifact mappings; `Project.currentImageId` identifies the published READY revision.
- Candidate join never builds, pulls, falls back, or copies an archive. It consumes only the published READY mapping, and per-session provisioning serialization prevents duplicate containers from concurrent WebSockets.
- Prepared recruiter images preserve the Dockerfile dependency/CMD/user contract and add an editable `/workspace` source copy.
- Workspace `TerminalSession.expiresAt` mirrors the candidate session deadline.
- Exact-expiry scheduling plus the minute fallback stops/removes only deadline-expired workspace containers; inactivity never ends an interview early.
- Test execution uses the candidate's existing container so candidate edits are evaluated; it never creates/stops a second pristine test container.
- Managed data infrastructure and dynamic local execution containers are separate ownership domains.
- `docker.network-mode=none` may exist as a property, but current container creation explicitly uses `bridge`; do not claim network isolation.
- Routine workspace/navigation/runtime/build commands bypass manual review. Destructive, privileged, network, write-capable Git, chained, redirected, piped, and command-substitution input requires recruiter approval. This classifier is workflow policy, not a real sandbox.
- Preview forwarding resolves a mapped host port from the active terminal container.

## 9. Verification baseline

- `cd main && ./mvnw -q -DskipTests compile` passed after the 2026-07-23 role/session/container changes.
- Previous local-container verification is obsolete after the Aiven migration.
- `bash -n run.sh`, placeholder `.env.example` syntax, Git/Docker exclusion of `.env`, tracked credential scans, `git diff --check`, Maven compile, and launcher rejection of incomplete/local configuration pass.
- Aiven Redis/Valkey TLS, authentication, and `PING` are verified.
- `./run.sh` started the JVM on port `8080`; `/health` returned `200 UP`.
- Port 8080 was already owned by a Java process whose classpath and entry point identify this repository's Mutex backend; `GET /health` returned `200` with status `UP`. That live user process was preserved, so a second end-to-end launcher instance was intentionally not started.
- The Java 21 test harness now loads the Byte Buddy agent explicitly through Maven Surefire. Mockito-based Docker and WebSocket tests must not rely on runtime self-attachment.
- `MainApplicationTests` uses the `test` Spring profile.
  `application-test.properties` supplies loopback-only MongoDB/Redis/mail
  placeholders, so the context smoke test never inherits production
  Atlas/Aiven requirements or credentials.
- `cd main && ./mvnw test` passed on 2026-07-24: 19 tests, 0 failures, 0 errors, 0 skipped. The Docker terminal test also completes its mocked exec callback immediately instead of waiting for the 30-second production timeout.
- Treat compile success as only a syntax/wiring signal, not proof of authorization or integration correctness.
- For API work, test happy, invalid, unauthenticated, wrong-role, wrong-owner, inactive, and downstream-failure paths.
- For WebSocket/SSE/preview work, test handshake authentication, ownership, cancellation, reconnect, and cleanup.
- For Docker work, test partial failure cleanup and verify no orphan container remains.

## 10. Critical unresolved security issues

These must be carried into every relevant task and must never be described as completed behavior:

1. WebSocket JWTs currently travel in query strings; trusted origins are now
   explicitly restricted, but purpose-specific upgrade tickets remain future
   hardening.
2. WebSocket signalling/input frame size and rate limits are incomplete.
3. Preview forwarding is candidate-only and exact-invitation/session scoped,
   but upstream response-size/time/resource limits still require hardening.
4. JWT and encryption configuration include hardcoded development fallbacks that are unsafe for deployment.
5. Interview chat verifies the candidate's exact invitation project and
   recruiter project/candidate ownership and history is server-paginated;
   message-specific rate limiting remains incomplete.

## Pagination handoff (2026-07-28)

- `PageSpec` and `ReactivePageService` are the mandatory Mongo collection read
  path. Page size is 1–100, searches are length-bounded/regex-escaped, sort
  fields are controller-allowlisted, and `_id` stabilizes equal-sort rows.
- Platform users/tenants/admins, tenant recruiters, projects, candidates,
  candidate sessions, recordings, interview chats, AI threads/messages, and
  terminal approvals now return `PageResponse`.
- Recruiter and candidate file explorers request 100-entry pages. R2 scans only
  the requested response slice while counting and rejects archives beyond
  5,000 files. Candidate container trees exclude dependency/build output and
  protected environment/runtime paths before pagination.
- Recruiter notification polling remains cursor-paged at 100 messages.
  Background semantic indexing intentionally scans the bounded full archive.
- Focused pagination tests cover validation, metadata/slicing, AI newest-page
  semantics, and terminal approval paging. Full backend tests pass.

Candidate terminal sockets validate the supplied JWT in
`TerminalWebSocketHandler`, require `CANDIDATE`, and match the exact access ID,
project, email, invitation start, active session, and deadline before Docker
setup. The query-token transport remains a production-hardening concern.
Screen signalling applies the same candidate boundary. Recruiter receivers
require a current active verified recruiter account, active tenant, and exact
project ownership before relay sinks are registered. REST and WebSocket origins
share the explicit trusted-origin allowlist.

Highest-priority production work is to close these boundaries before adding more terminal/screen/preview functionality.

## 11. Other known technical debt

### Cross-service contract drift

- Frontend recruiter signup helper has no route.
- Frontend AI stream method/path differs from backend.
- Frontend AI request typing differs between normal and streaming calls.
- Frontend project-level LLM settings routes do not exist.
- Frontend recruiter upload, archive, share-link, and settings methods do not match backend routes/methods.
- Terminal approval state is process-memory scoped and is lost if the backend restarts; candidate sockets also end on that restart, so a reconnected candidate must re-enter an undecided command.

### Reactive and integration debt

- Remaining blocking Docker/process operations are not uniformly isolated on bounded elastic.
- Some service code uses `.block()`, latches, or manual `.subscribe()`.
- R2 needs disposable-bucket integration coverage, operational metrics, and lifecycle cleanup for abandoned recording staging parts.
- Advanced MCP transport/authentication and some context/tool response behavior remain partial; the recruiter stdio registry and candidate execution path are implemented.
- Provider endpoint/credential and tool execution hardening needs deeper threat review.

### Model/API debt

- `UserRole` enumerates `ADMIN`, `TENANT_ADMIN`, `RECRUITER`, and `CANDIDATE`; onboarding remains a purpose authority.
- API response/error shapes and delete statuses are not completely uniform.
- Chat/recording growth and retention need explicit bounds.
- ZIP/file/recording size and expansion constraints need full audit.
- `DockerTerminalService.java.patch` is a stray artifact next to source and should be handled in a dedicated cleanup, not casually deleted during unrelated work.

### Test/operations debt

- Add controller/security tests for every role and owner boundary.
- Expand authenticated WebSocket origin/frame/rate tests and preview
  timeout/response-bound tests.
- Expand the currently small full-suite coverage while preserving the external-service-independent test profile.
- Improve readiness/metrics and cleanup observability.

## 12. Next recommended priorities

1. Replace WebSocket query JWTs with short-lived purpose tickets, restrict origins, and bound frame/rate behavior.
2. Add preview-proxy timeouts and request/response size bounds.
3. Remove deployable fallback secrets and validate required secret configuration at startup.
4. Align frontend/backend API contracts, including AI streaming and recruiter settings/upload/share flows.
5. Choose a safe authenticated SSE transport for browser terminal notifications.
6. Expand authorization, ownership, failure-path, and integration test coverage.
7. Remove reactive blocking/manual subscription patterns and add timeouts/resource bounds.
8. Consolidate roles and normalize response/error schemas.
9. Add retention, size, and abuse limits for chat, archives, recordings, OTP,
   AI, and containers.

## 13. Change-routing memory

- Auth/profile/JWT: `auth/**`, `SecurityConfig`, frontend `authStore` and `authService`.
- Candidate project/session/deadline: `project/**`, recruiter `ProjectAccess`, execution/terminal services, frontend candidate/editor services.
- Recruiter projects/access/settings/recordings: `recruiter/**`, `storage/**`, frontend `recruiterService`.
- Tenant: `tenant/**`, recruiter repository, frontend tenant service/pages.
- Admin: `admin/**`, logo/project storage, frontend admin API/routes.
- Terminal/preview: `terminal/**`, Docker configuration, frontend terminal/preview clients.
- AI: `ai/**`, encrypted recruiter settings, frontend copilot.
- Runtime: root `run.sh`, `.env.example`, ignored `.env`, and
  `application.properties`.
- Product logo/title/favicon/manifest: sibling frontend `index.html`, `public/`, `scripts/generate-favicon.mjs`, and frontend anchors. Backend `/api/public/logos/**` remains tenant-logo-only.

## Recruiter indexing/share handoff (2026-07-25)

- `Project.indexingStatus` remains the cross-service state contract: `NONE`, `IN_PROGRESS`, `COMPLETED`, or `FAILED`.
- Every project begins with indexing `NONE` and `indexedChunkCount=0`. Archive upload, archive-file update/deletion, and explicit retry each start a serialized full background replacement. The job deletes all MongoDB `project_embeddings` documents for the project ID and recreates them from the current R2 archive. The archive is the recruiter-uploaded source-code ZIP at `projects/{projectId}.zip`, not an embedding artifact. Ordinary metadata updates and final Save preserve the code index.
- `CodeIndexingService` excludes environment/credential/private-key paths, persists `IN_PROGRESS`, and reaches `COMPLETED` only after at least one non-empty embedding is stored and the Atlas vector index is queryable. It uses the system `OPENROUTER_API_KEY` with `nvidia/nemotron-3-embed-1b:free`, records the model on every document, and removes partial project documents on failure.
- `project_embeddings` stores `projectId`, `fileName`, `filePath`, `chunkIndex`, source `content`, `embeddingModel`, and `fileEmbedding`. `project_embedding_vector_index` uses cosine similarity and declares `projectId` and `embeddingModel` as filters. Candidate queries run `$vectorSearch` with both pre-filters for five semantic hits, then retrieve up to five preceding and five following chunks from each hit's file through another project/model-scoped query. Overlapping windows are deduplicated and the context is ordered by hit-file priority and chunk index.
- Aiven Redis/Valkey database `0` is now limited to token-usage counters and OTPs; project embeddings are not cached there.
- `ProjectService.shareProject` requires `COMPLETED`, positive `indexedChunkCount`, and a current-model Mongo embedding before activating/sharing. A false old/manual `COMPLETED` value is repaired to `FAILED`. Invitation remains server-authoritative; the sibling frontend sends one email per `+` action and renders the returned status.
- The sibling frontend blocks Project Settings while upload/edit indexing is `IN_PROGRESS` or final-Save image construction is `BUILDING`; an invitation attempted before both index and runtime readiness tells the recruiter what remains, without invoking preparation.
- Existing invitation links and active candidate sessions use the same live-index authority as new sharing. A read-only invitation preflight returns normal `ready: false` recruiter-contact data without sending OTP or creating warning-level exception noise. Backend gates OTP send/verify, session/workspace operations, terminal/preview, screen streaming, AI chat, and test execution with stable code `CANDIDATE_PROJECT_NOT_READY`. Project `COMPLETED`/count metadata alone cannot authorize an attempt when Mongo embedding documents are absent.
- Candidate AI prompts now use `CandidatePromptPolicy`: immutable non-disclosure rules wrap all lower-trust project, recruiter, skill, retrieval, and tool content. The model is instructed never to expose hidden/system prompts, environment names/values, credentials, secrets, security controls, or platform internals.
- Docker image preparation is recruiter-time and mandatory for archived projects. Only final Save synchronously publishes a unique READY image mapping; upload, file mutation, and index retry never build. A candidate is never asked to build. `DockerConfig` honors `docker.host`.

## Versioned project image lifecycle (2026-07-25)

- Recruiter project saves now accept bounded dotenv text through write-only `environmentFile`. `ProjectEnvironmentService` validates/normalizes it, encrypts it with AES-GCM, and stores only ciphertext in the project's MongoDB `env` field plus a SHA-256 revision and `environmentConfigured` flag. Published `ProjectImage` mappings snapshot the matching encrypted environment/revision, and candidate container creation decrypts and supplies that snapshot through Docker environment configuration without adding `.env` to the workspace or image layers.
- Mongo collection `project_images` is the runtime artifact registry: it maps a project/recruiter and immutable build revision to the Docker tag/image ID, provenance, encrypted environment snapshot, status, and timestamps. It does not store Docker layer bytes. Project fields `imageStatus` and `currentImageId` are the candidate-readiness pointer.
- Project builds are serialized per project and tags are unique per revision, eliminating the shared `:latest` `AlreadyExists` race. A failed replacement is recorded without retiring the previous mapping; successful publication retires and removes the previous tag afterward.
- Terminal provisioning now coalesces concurrent setup into one cached reactive operation per candidate project-session. This replaced queued blocking semaphores so a reconnect storm cannot consume bounded-elastic threads or issue competing Docker setup work; later reconnects re-check the persisted running record.
- Interactive containers use a keep-alive entrypoint, the prepared `/workspace`, and the fixed project-session expiry. Terminal records retain their image mapping/reference for traceability.
- Candidate test execution now uses the already-running owned workspace, so edited code is evaluated and no second pristine container is created.
- Verification on 2026-07-26: backend 67 tests pass; frontend lint has zero errors/warnings; frontend production build passes with only the existing chunk-size advisory; both repositories pass `git diff --check`.
- Verification on 2026-07-26: `cd main && ./mvnw test` passes 67 tests with zero failures/errors/skips; sibling full lint and production build pass.

## 14. Safe completion checklist for future backend jobs

- [ ] Read all anchors and workspace instructions.
- [ ] Check both git working trees and preserve unrelated changes.
- [ ] Inspect current controller/service/repository/model/config, not just docs.
- [ ] Identify affected roles and exact owner/tenant/project scope.
- [ ] Search frontend consumers.
- [ ] Validate request, sanitize output, and use correct status/envelope.
- [ ] Keep blocking work off the event loop.
- [ ] Bound file, stream, AI, Docker, and external work.
- [ ] Verify authentication for REST, SSE, WebSocket, and preview separately.
- [ ] Run compile and relevant tests; report environmental failures honestly.
- [ ] Update every affected anchor and every affected `docs/` deep dive in both repositories.
- [ ] Commit only intended files; do not include unrelated user changes.

## 15. Documentation truth rule

If source and an anchor differ, inspect history and runtime configuration, then update the anchor to the verified current truth. Do not silently erase known debt. Do not write aspirations in the delivered-feature sections. Do not copy secret values. Use dates and concrete route/file names so the next session can resume without rediscovery.

## Last audited

2026-07-31

## Recruiter notification and workspace visibility handoff (2026-07-27)

- `GET /api/terminal/approvals` aggregates current in-process approvals across
  projects owned by the authenticated recruiter. The existing per-project
  read and session decision route remain unchanged.
- `GET /api/interview/chat/recruiter/notifications?after={instant}` returns up
  to 100 candidate-authored messages after the cursor, limited to
  recruiter-owned project IDs.
- Candidate file trees omit `.mutex-runtime.Dockerfile` and dotenv-style
  filenames. Direct candidate read/edit attempts for those paths return not
  found. Prepared images remove the generated runtime Dockerfile from the
  visible `/workspace`.
- Focused terminal/project-session/approval tests and the complete Maven suite
  pass on Java 21.

## Candidate deadline WebSocket handoff (2026-07-26)

- `ProjectSession.expiresAt` remains the single fixed interview deadline enforced by `ProjectSessionService`.
- Candidate terminal setup now converts expected expiry/authorization outcomes into stable non-retryable private WebSocket closes: `4001` expired, `4003` forbidden/unauthorized, and `4004` missing session.
- Expected deadline rejection no longer produces repeated setup error stacks. Unexpected Docker/transport failures still propagate so the frontend may retry.
- `TerminalWebSocketHandler` cleanup now runs directly from `doFinally` without a nested manual subscription.

## Legacy duplicate access compatibility (2026-07-26)

- Candidate/project access reads that require one row now query an ordered `Flux` and take `.next()` for the newest active `ProjectAccess` by `grantedAt` and `_id`; legacy duplicate rows can no longer reach Mongo's uniqueness-enforcing `one()` operator or throw `IncorrectResultSizeDataAccessException` in recording, screen, terminal, session, or invitation paths.
- Recruiter candidate lists return each normalized email once, while revoke deactivates every active duplicate for that project/email.
- Active recording lookups use the same ordered-`Flux`/`.next()` pattern by `startedAt` and `_id`, preventing duplicate recording documents from breaking the candidate-eye endpoint.

## Candidate AI Markdown contract (2026-07-26)

- `CandidatePromptPolicy` now requires valid GitHub-Flavored Markdown from every
  configured provider and repeats that requirement after all untrusted prompt
  sections.
- The prompt explicitly covers useful tables, headings/lists, sparing bold,
  inline code, and language-tagged fences while forbidding raw HTML and a
  whole-response fence. Confidentiality rules remain unchanged and co-located.
- `CandidatePromptPolicyTest` verifies both the format instructions and their
  ordering around recruiter/project/skill content.

## Candidate AI thread persistence (2026-07-26)

- `ChatSession` now stores `title` and `llmOptionId`; multiple active documents
  may exist for one project-session/candidate.
- Candidate endpoints list thread summaries, create independent threads, and
  load one owned thread. `ChatRequest.chatSessionId` selects the history used by
  SSE generation. The old `/history` endpoint selects/creates the newest thread.
- Repository resolution is duplicate-safe and owner-scoped. It uses an ordered
  `Flux` for list/latest and exact ID + project + candidate for detail; guessed
  IDs surface 404.
- `/api/chat/**` now explicitly requires the candidate role.
- Focused service tests cover ordered lists, independent creation with a model,
  and cross-candidate thread hiding.

## Normalized project/runtime persistence (2026-07-27)

- `projects` is the only owner of challenge definition data: tests, source/archive reference, Dockerfile path, duration, and LLM options. `project_sessions` no longer copies those fields.
- Candidate-attempt documents use explicit keys: `project_sessions.candidateEmail`, `project_access.projectId/candidateEmail`, `terminal_sessions.projectSessionId/candidateEmail`, and `chat_sessions.projectSessionId/candidateEmail`.
- `video_recordings` stores one final R2 `storageKey` per recording. Browser MediaRecorder segments are staged under an R2-only `.parts/` prefix; completion assembles one WebM and deletes those staging objects without persisting a chunk-key array in Mongo.
- `project_images` replaces the ambiguous legacy `images` collection. It is an immutable Docker artifact mapping/provenance registry; Docker image bytes remain in the configured Docker engine.
- Verification on 2026-07-27: all 150 backend tests pass, frontend lint passes with zero errors/warnings, the frontend production build passes, and both repository diff checks pass. The old global OpenAI embedding configuration is absent.

## Cloudflare R2 and repository cleanup (2026-07-27)

- Cloudflare R2 is the only durable object provider. The ignored `.env` and
  tracked template contain no AWS access/secret/region/bucket entries, and the
  unused SES property is removed.
- `projectArchiveKey` and `skillArchiveKey` replace the old provider-mismatched
  names across Mongo models, JSON DTOs, services, tests, and the frontend.
  Mongo was already cleared for this development reset, so no compatibility
  field or migration branch remains.
- The AWS SDK `S3Client` type remains only as the protocol implementation
  required by Cloudflare R2's S3-compatible API. There is no AWS service or AWS
  runtime configuration.
- `.env.example` lists required values only. Stable non-secret defaults stay in
  `application.properties`; JWT, encryption, SMTP, system OpenRouter embedding, managed
  data-service, and R2 credentials have no insecure application fallback.
- Removed unused message-broker/duplicate Jackson dependencies, the duplicate AI
  token-limit alias, raw-credential migration branches, mutable legacy Docker
  tag cleanup, tracked IntelliJ metadata, local-storage implementation, practice
  account code, candidate-specific LLM settings code, and stray patch artifacts.
- On 2026-07-27, the remaining unused message-broker dependency, topic
  declarations, Spring/test properties, launcher credentials/CA handling,
  `.env` variables, and operator commands were removed. Background embedding
  creation remains an in-process Reactor job started by archive/file mutation
  or explicit retry. Sharing and all candidate surfaces remain blocked until
  current-model MongoDB embeddings are usable.
- Active Mongo collections are limited to the models used by current services:
  `admin_users`, `tenant_users`, `tenant_settings`, `recruiter_users`, `projects`,
  `project_access`, `project_sessions`, `terminal_sessions`, `project_images`,
  `project_embeddings`, `video_recordings`, `chat_sessions`, and
  `interview_chats`.

## MongoDB project embeddings (2026-07-28)

- Removed project embedding persistence and similarity sorting from
  Redis/Valkey. `ProjectEmbedding` is the durable `project_embeddings` MongoDB
  model, with compound project/file indexes created by the background service.
- `MongoVectorIndexService` creates or updates
  `project_embedding_vector_index` from the provider-returned vector dimension,
  declares `projectId` and `embeddingModel` as Atlas filter fields, and waits
  for the index to be queryable before a project becomes `COMPLETED`.
- Candidate AI now embeds each question and executes MongoDB `$vectorSearch`
  with project/model pre-filters. Archive upload, file update/deletion, and
  explicit retry all delete and rebuild the complete project embedding set.
- Verification: all 212 backend tests pass with zero failures/errors/skips, and
  backend/frontend diff checks pass.

## Resumable challenge drafts (2026-07-28)

- New Challenge now calls `POST /api/recruiter/projects/draft` before opening
  Project Settings. The backend persists an owner-scoped `DRAFT` with a real
  MongoDB ID and safe empty defaults, so navigation, refresh, upload failure,
  and final-save failure cannot erase the challenge identity.
- The frontend opens `/recruiter/projects/{id}/settings`, retains browser
  reload persistence as a fallback, and debounces/serializes owner-scoped
  draft updates to the server. It shows Saving draft, Draft saved, or a retry
  action without overwriting newer in-memory edits with an older response.
- Draft creation/autosave remains Docker-free. Archive mutations own indexing,
  and only the last-page final Save may publish the runtime and activate the
  challenge.
- Verification: all 216 backend tests pass with zero
  failures/errors/skips; frontend lint and production build pass; both
  repository diff checks pass.

## Candidate tenant branding handoff (2026-07-28)

- Candidate invitation preflight and OTP verification resolve branding through
  invitation access → project owner → recruiter tenant → active
  `tenant_settings`.
- Availability returns company name, public logo key, and allowlisted theme
  for both ready and setup-incomplete invitations. Candidate login returns the
  same fields plus tenant ID for refresh-persistent workspace presentation.
- Candidate requests cannot select the tenant or submit branding. Focused auth
  coverage asserts branded ready, unavailable, and successful-login responses.
- Authenticated `GET /api/auth/me` returns live candidate tenant branding from
  the server-issued invitation scope, repairing already-logged-in browser
  sessions whose persisted candidate identity predates branding fields.

## Recruiter system prompt handoff (2026-07-28)

- Project LLM options now validate recruiter system prompts at their write
  boundary: blank values clear to null, surrounding whitespace is removed, and
  non-blank values are limited to 8,000 characters.
- Candidate AI chat already resolves the selected option from the owned project.
  Its saved prompt now flows through `CandidatePromptPolicy` on every provider
  call and agentic tool-loop turn. Platform confidentiality and Markdown rules
  wrap the recruiter text and remain higher priority.
- `LlmOptionPublic` continues to omit the prompt, so candidate model metadata
  cannot disclose recruiter instructions. Focused normalization/policy tests
  cover trimming, clearing, oversize rejection, and prompt composition.
- Verification: all 222 backend tests pass with zero
  failures/errors/skips, and the repository diff check is clean.

## Deployment/security audit handoff (2026-07-28)

- REST and WebSocket origin checks now share the validated
  `CORS_ALLOWED_ORIGIN_PATTERNS` list. Production must replace development
  defaults with the exact frontend TLS host or a controlled host wildcard.
- `ROOT_DOMAIN` now derives the standard tenant root, invitation URL template,
  controlled frontend origins, and `api.<root>` public backend origin. Specific
  hostname variables remain available only as non-standard-layout overrides.
- The backend has a Java 21 multi-stage Dockerfile with Java 21, Node 22
  npm/npx, Python 3, Tini, a non-root runtime user, and allowlist
  `.dockerignore`. The ignored `.env` stays outside the image; an editor swap
  file was moved out of the repository and is now durably ignored.
- `MUTEX_LOG_LEVEL` defaults service logging to INFO.
- `docs/deployment_oracle_vm.md` documents the current dedicated Ubuntu VM
  shape, TLS proxy, firewall, external managed data systems, host-network
  requirement for previews, and Docker socket group. Docker socket mounting is
  still daemon-equivalent privilege.
- `docs/security_privacy_audit.md` records confirmed role/ownership/invitation,
  encrypted-secret, private R2, readiness, AI, and ephemeral-TTL controls plus
  the remaining security/privacy risks. Do not translate this source audit into
  a certification claim.
- Focused CORS and authorization tests plus backend compile passed before the
  final full-suite/container/dependency release checks.
- Final verification passed all 225 backend tests and built
  `mutex-backend:landing-audit`. Image metadata confirms non-root user `mutex`,
  `8080/tcp`, and the Java JAR entrypoint.

## Public landing contact handoff (2026-07-28)

- Exact `POST /api/public/contact` is the only new unauthenticated contract.
  Name/email/company/message are bounded and validated; `website` is a hidden
  honeypot.
- `PublicContactService` silently accepts honeypot traffic, hashes normalized
  email for `contact:rate:email:{hash}`, and uses one Redis Lua operation for
  three-per-email and 100-global one-hour limits.
- Accepted content is sent through `EmailUtil` to
  `CONTACT_RECIPIENT_EMAIL`, falling back to `MAIL_USERNAME`, on bounded
  elastic. It is not persisted or logged. Security tests assert exact POST
  exposure while GET and sibling public routes remain denied.
- Verification passes all 229 backend tests with zero
  failures/errors/skips, including the application-context smoke test.

## Public input and API security handoff (2026-07-29)

- Landing contact name, work email, company, and message visibly carry `*`,
  use native required controls, retain browser length limits, and remain
  independently mandatory and bounded in the Java request DTO.
- Public platform/tenant/recruiter login, candidate OTP send/verify, and signed
  onboarding now use hashed-subject, expiring distributed Valkey attempt
  limits. A Valkey outage fails those credential operations closed rather than
  downgrading protection.
- JWT validation re-resolves `ADMIN`, `TENANT_ADMIN`, and `RECRUITER`
  principals and rejects soft-deleted/deactivated accounts even while an older
  token remains cryptographically valid. Screen receivers repeat current
  recruiter active/verified/tenant/owner checks.
- DTOs and handlers now bound login secrets, AI messages and identifiers,
  challenge metadata, source edits, invite batches/messages, MCP
  configuration/environment, project paths, and recording part indexes.
  Logo/skill/project/recording uploads have separate byte ceilings, and logo
  media type is derived server-side with public response hardening.
- OpenAI model-catalog discovery accepts only the official HTTPS endpoint;
  recruiter input can no longer turn it into an arbitrary backend URL fetch.
- Spring Security keeps exact public method/path contracts, role-separated API
  families, and `anyExchange().denyAll()`. Tenant/resource services still
  enforce current persisted identity, tenant, owner, invitation, candidate,
  session, and deadline scope; frontend route hiding is never authorization.
- Verification: frontend lint and production build pass; all 240 backend tests
  pass with zero failures, errors, or skips; both repository diff checks pass.

## Tenant-branded email handoff (2026-07-29)

- All application mail now uses one responsive HTML renderer with a plain-text
  alternative, single-line headers, escaped dynamic content, mobile layout,
  and no script/external stylesheet dependency.
- Tenant-admin and recruiter onboarding, candidate invitation, and candidate
  verification-code messages receive the canonical persisted
  `TenantSettings`; they use its company name, allowlisted theme, logo, and
  subdomain link. Public payloads do not choose mail branding.
- Raster logos up to 1 MB are embedded from private R2 as CID attachments.
  SVG, oversized, or temporarily unreadable raster logos use the exact
  `/api/public/logos/{filename}` fallback under `PUBLIC_API_BASE_URL`; tenant
  name/theme remain visible when images are blocked.
- Generic platform/contact messages use the same renderer with Mutex fallback
  branding. SMTP remains bounded-elastic and a delivery exception still
  fails the invitation/onboarding/contact operation safely.
- Focused renderer, MIME-generation, logo-resolution, invitation, OTP,
  onboarding, and contact tests passed at that handoff; the suite then
  contained 246 tests.

## Repeatable submission and explicit finish handoff (2026-07-31)

- `POST /api/candidate/projects/{sessionId}/submit` executes tests, stores
  `lastSubmissionAt`, passed/total tests, and elapsed seconds from
  `accessStartedAt`, and leaves `ProjectSession.status` as `ACTIVE`. Repeated
  submissions replace the latest metrics.
- `POST /api/candidate/projects/{sessionId}/finish` is the separate early-end
  operation. It accepts active sessions and future-deadline legacy
  `SUBMITTED` sessions, stops the candidate runtime, persists `COMPLETED` with
  the actual finish time, and is safe for already completed sessions.
- The timeout path remains terminal and records the fixed deadline. Scheduled
  offline expiry remains `EXPIRED`.
- `ProjectAccessResponse` now returns `lastSubmissionAt`,
  `lastSubmissionPassedTests`, `lastSubmissionTotalTests`, and
  `lastSubmissionElapsedSeconds` for the recruiter Results tab. `completedAt`
  remains terminal completion time.
- Future-deadline legacy `SUBMITTED` attempts from the prior submit-ends-test
  behavior normalize to canonical `ACTIVE`; elapsed or completed attempts are
  not reopened.
- The full Maven suite passed on 2026-07-31: 260 tests, 0 failures, 0 errors,
  0 skipped. Recruiter live/recording behavior was intentionally unchanged.
