# Backend Architecture Reference

This file is the technical map of `mutex-backend-service`. Read it before changing runtime behavior, routes, authentication, persistence, execution containers, AI, recordings, or cross-service contracts. It documents the implementation as it exists on 2026-07-19; statements under **Known debt** describe gaps and must not be mistaken for finished guarantees.

## 1. Service identity

- Product: Mutex, a role-based coding-practice, assessment, project authoring, and tenant-management platform.
- Repository: `mutex-backend-service`.
- Application source root: `main/`.
- Java package root: `com.mutex`.
- Entry point: `main/src/main/java/com/mutex/main/MainApplication.java`.
- Build wrapper: `main/mvnw`.
- Canonical local startup command: `./run.sh` from the service root.
- Default local origin: `http://localhost:8080`.
- API style: reactive REST plus SSE and WebSocket channels.
- Persistence: MongoDB Atlas through reactive Spring Data.
- Managed infrastructure: MongoDB Atlas plus Aiven Redis/Valkey and Aiven Kafka over TLS.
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
| Messaging configuration | Spring Kafka and Reactor Kafka |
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

The backend itself runs on the laptop. MongoDB, Redis/Valkey, and Kafka are managed external services; no repository Compose stack is part of normal startup.

```text
Browser / mutex-web-service
             |
             | REST, SSE, WS
             v
localhost:8080 — local Spring Boot JVM
       |            |             |             |
       v            v             v             v
 MongoDB Atlas  Aiven Valkey   Aiven Kafka   Docker socket
                  TLS           SASL/TLS          |
                                                  v
                                         execution containers
```

- `run.sh` uses `set -a` to source and export only the trusted shell-compatible service-root `.env`, then restores `set +a`; no secondary override file or `.aiven/` directory participates in startup.
- `.env` supplies every managed-service endpoint, credential, protocol setting, and the Aiven Kafka project CA as single-line `KAFKA_CA_CERT_BASE64`. `run.sh` validates required variable names without printing values, rejects local Redis/Kafka endpoints, and requires Redis TLS plus Kafka `SASL_SSL`.
- At startup, `run.sh` creates a mode-`600` temporary file under `${TMPDIR:-/tmp}`, decodes `KAFKA_CA_CERT_BASE64` using the platform's GNU/BSD base64 form, verifies the decoded content is PEM, exports its absolute path as `KAFKA_SSL_TRUSTSTORE_LOCATION`, unsets the encoded value before Maven starts, and deletes the temporary certificate when the launcher exits.
- MongoDB remains external Atlas. Redis/Valkey uses host, port, username, password, database, and TLS settings. Kafka uses bootstrap servers, username/password SASL, mechanism, security protocol, and PEM truststore settings.
- The supplied Aiven Kafka endpoint presents an Aiven project CA rather than a CA trusted by the laptop JVM. Its exact PEM content is retained as base64 in ignored `.env` and materialized only for the process lifetime; disabling TLS verification is not an accepted workaround.
- `docker-compose.yml`, `main/compose.yaml`, and the Spring Boot Compose runtime dependency were removed. `run.sh` does not inspect, start, stop, or create Redis, Kafka, or ZooKeeper containers.
- It changes into `main/` and runs `./mvnw spring-boot:run` as its foreground child; retaining the launcher shell is required so its exit trap can remove the temporary Kafka CA file.
- Ctrl+C stops only the local JVM. Managed Aiven/Atlas services continue independently.
- Dynamic project execution still uses the local Docker daemon through Docker Java; removing dependency containers does not remove the IDE terminal/execution-container requirement.
- Port `8080` conflicts are operational state. Identify and stop the stale listener; do not silently move the backend or edit application contracts to evade the conflict.

## 4. Bootstrap and request lifecycle

1. `MainApplication` starts component scanning and scheduling.
2. Configuration creates MongoDB, Redis, Kafka, Docker, CORS, OpenAPI, static-resource, WebSocket, and security components.
3. An incoming REST request passes through the WebFlux security chain.
4. `JwtAuthFilter` reads only `Authorization: Bearer <token>` and, when valid, places an authenticated principal and `ROLE_<role>` authority into the reactive context.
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
  SecurityConfig, CorsConfig, WebSocketConfig, WebConfig, OpenApiConfig
  DockerConfig, RedisConfig, KafkaConfig, LocalStorageService

com.mutex.common
  ApiResponse, ApiException, GlobalExceptionHandler
  EmailUtil, EncryptionUtil, HealthController

com.mutex.auth
  AuthController, AuthService, JwtService, JwtAuthFilter, OtpService
  PracticeUser, RecruiterUser, TenantUser, UserRole
  auth request/response DTOs and reactive repositories

com.mutex.project
  ProjectController, ProjectService, ProjectSessionService
  ProjectGeneratorService, Project, ProjectSession, ProjectFile, LlmOption
  project DTOs and repositories

com.mutex.admin
  AdminAuthController, AdminController
  AdminUser and AdminUserRepository

com.mutex.tenant
  TenantAdminController and tenant-administration flows

com.mutex.recruiter
  RecruiterController, ScreenRecordingService
  ProjectAccess, ScreenRecording, UserLLMSettings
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
  LlmApi abstraction and OpenAI/Claude/Gemini adapters
  MCP client/mapping, chat models/DTOs/repository

com.mutex.interview
  InterviewChatController, InterviewChat and repository
```

Controllers own HTTP details, services own orchestration and authorization-sensitive business logic, repositories own persistence queries, models own stored shape, and DTOs own public request/response shape. Do not return password hashes, encrypted credentials, internal storage keys, or other persistence-only fields.

## 6. Route and authorization matrix

### Public or specially permitted

- `OPTIONS /**`: CORS preflight.
- `/health`: health response.
- `/api/auth/**`: signup, login, and OTP operations, except the exact `/api/auth/me` matcher described below.
- `/api/admin/auth/login`: administrator login.
- `/api/tenant-admin/public/**`: onboarding completion.
- `/api/public/**`: public static assets such as tenant logos.
- `/ws/**`: currently permitted at the HTTP security layer.
- Swagger/OpenAPI routes configured in `SecurityConfig`.

### Authenticated or role-limited

- Exact `/api/auth/me`: authenticated and deliberately matched before public `/api/auth/**`.
- `/api/admin/**`: `ADMIN`.
- `/api/tenant-admin/**`: `TENANT_ADMIN`, except public onboarding.
- Recording upload, upload-URL, and completion exceptions: any authenticated principal where explicitly matched.
- `/api/recruiter/**`: `RECRUITER` after the recording exceptions.
- `/api/practice/**`: `PRACTICE` or `CANDIDATE`.
- Remaining unmatched API routes: authenticated.
- `TerminalController.notifications`: method-level `hasRole('RECRUITER')`.

Matcher ordering is security behavior. Exact exceptions must precede broader wildcards.

## 7. Complete HTTP endpoint inventory

### Authentication and profiles — `/api/auth`

- `POST /signup/practice`: create a practice learner and initiate verification.
- `POST /login/tenant-admin`: tenant administrator login.
- `POST /login/practice`: practice learner login.
- `POST /login/recruiter`: recruiter login.
- `POST /verify-email`: validate an OTP.
- `POST /resend-otp`: issue a replacement verification OTP.
- `POST /send-candidate-otp`: send assessment candidate access OTP.
- `POST /login/candidate`: candidate OTP login.
- `GET /me`: return the sanitized current practice, recruiter, or candidate profile.
- `PUT /me`: update display name for supported practice/recruiter profiles.

There is currently no implemented `POST /api/auth/signup/recruiter`, even though the frontend service exposes a client helper for it.

### Practice projects and templates

- `GET /api/templates`: list active public templates. Security currently falls through to authenticated access despite the public-template name.
- `GET /api/templates/{id}`: retrieve one template.
- `POST /api/practice/projects`: start a project session from a template or supported request.
- `GET /api/practice/projects`: list the current user's sessions.
- `GET /api/practice/projects/{id}`: load one owned session.
- `PUT /api/practice/projects/{id}/files/content`: update a session file.
- `GET /api/practice/projects/{id}/files/content`: read a session file.
- `GET /api/practice/projects/{id}/tree`: obtain the file tree.
- `GET /api/practice/projects/{id}/download`: download the project archive.
- `POST /api/practice/projects/{id}/submit`: submit the session.
- `PUT /api/practice/projects/{id}/timer`: persist elapsed seconds.

### Execution — `/api/execution`

- `POST /projects/{projectId}/run`: execute public/private test cases and return structured results.

### AI chat — `/api/chat`

- `POST /{projectId}/message`: send a chat request and stream model chunks as `text/event-stream`.
- `GET /{projectId}/history`: load chat history for the authenticated user/project.
- `DELETE /{projectId}/history`: clear history.
- `POST /{projectId}/index`: index project code for retrieval.

### Recruiter — `/api/recruiter`

- `POST /llm/models/fetch`: query provider model metadata.
- `POST /projects/generate`: generate project material with an LLM.
- `POST /projects`: create a recruiter-owned project.
- `GET /projects`: list the current recruiter's projects.
- `GET /projects/{projectId}`: read an owned project.
- `PUT /projects/{projectId}`: update an owned project.
- `DELETE /projects/{projectId}`: delete/deactivate an owned project.
- `POST /projects/{projectId}/upload`: upload a ZIP to an existing project.
- `PUT /projects/{projectId}/files`: write or replace a file.
- `DELETE /projects/{projectId}/files`: delete a file.
- `GET /projects/{projectId}/files-tree`: list the archive tree.
- `GET /projects/{projectId}/file-content`: read one file.
- `PUT /projects/{projectId}/testcases/{tcId}`: update a test case.
- `DELETE /projects/{projectId}/testcases/{tcId}`: remove a test case.
- `POST /projects/{projectId}/share`: grant candidate access.
- `GET /projects/{projectId}/access`: list grants.
- `PUT /projects/{projectId}/access/{email}/revoke`: revoke a grant.
- `GET /projects/{projectId}/settings/llm/{email}`: return sanitized candidate/project LLM settings.
- `POST /projects/{projectId}/settings/llm/{email}`: save encrypted LLM settings.
- `GET /projects/{projectId}/recordings/{email}`: recording metadata/chunks.
- `POST /projects/{projectId}/recordings/chunk`: ingest recording chunk metadata/content.
- `GET /recordings/upload-url`: upload instruction/URL contract.
- `GET /recordings/view-url`: view instruction/URL contract.
- `POST /recordings/complete`: finalize a recording.
- `POST /recordings/upload`: multipart recording upload.
- `GET /projects/{projectId}/video-recordings/candidates`: list recorded candidates.
- `GET /projects/{projectId}/video-recordings/candidates/{userEmail}`: list one candidate's recordings.
- `GET /recordings/view`: serve/view a recording.

### Tenant administration — `/api/tenant-admin`

- `GET /me`: sanitized tenant profile.
- `PUT /me`: display-name update with password hash removed from output.
- `GET /recruiters`: list recruiters belonging to the current tenant.
- `POST /recruiters`: invite/create a recruiter under that tenant.
- `DELETE /recruiters/{id}`: remove/deactivate a tenant-owned recruiter.
- `POST /public/onboard`: finish onboarding from the limited onboarding token.

### Platform administration

`/api/admin/auth`:

- `POST /login`, `GET /me`, `GET /users`, `POST /users`, `PUT /users/{id}`, `DELETE /users/{id}`.

`/api/admin`:

- Project authoring: `POST /projects`, `GET /projects`, `GET /projects/{id}`, `PUT /projects/{id}`, `PATCH /projects/{id}/toggle`, `DELETE /projects/{id}`.
- Project archives/files: `POST /projects/{id}/upload`, `GET /projects/{id}/files-tree`, `GET /projects/{id}/file-content`.
- AI authoring: `POST /projects/generate`.
- Tests: `PUT /projects/{id}/testcases/{tcId}`, `DELETE /projects/{id}/testcases/{tcId}`.
- Recruiters: `GET /recruiters`, `POST /recruiters`, `DELETE /recruiters/{id}`.
- Tenant admins: `GET /tenant-admins`, multipart `POST /tenant-admins`, multipart `PUT /tenant-admins/{id}`.

### Interview communication — `/api/interview/chat`

- `GET /{projectId}/{candidateEmail}`: load project/candidate messages.
- `POST /api/interview/chat`: append a message.

### Terminal and preview

- `POST /api/terminal/{sessionId}/approve-command`: respond to a pending command decision.
- `GET /api/terminal/notifications/{projectId}`: recruiter-only SSE notification stream.
- `/api/preview/{sessionId}/{port}/**`: proxy HTTP traffic to a mapped execution-container port.

## 8. WebSocket channels

- `/ws/terminal/{projectId}` connects a browser terminal to a Docker-backed session.
- `/ws/screen/**` relays screen-sharing/WebRTC signalling messages.
- WebSocket handler mapping order is `-1` so it takes precedence over ordinary handlers.
- The frontend currently includes a token query parameter, but the handlers do not validate it or establish an authenticated principal.
- Screen sessions accept project/email/role-style routing data without cryptographically validating identity or ownership.
- Terminal lookup does not yet prove that the socket principal owns the requested project/session.
- These are critical security gaps, not intended architecture. Before production, authenticate the handshake, bind identity from verified credentials, enforce project/session ownership, and use origin restrictions.

## 9. Domain model and MongoDB collections

All major collections use an integer `active` field for soft-deletion/filtering and timestamps where implemented.

| Collection/model | Important stored fields |
|---|---|
| `admin_users` / `AdminUser` | id, active, email, passwordHash, name, createdBy, createdAt |
| `practice_users` / `PracticeUser` | id, active, name, email, passwordHash, college, dob, passout year, current company, LinkedIn, role, verification, timestamps |
| `recruiter_users` / `RecruiterUser` | id, active, name, companyEmail, passwordHash, company, website, tenantId, role, verification, timestamps |
| `tenant_users` / `TenantUser` | id, active, name, email, passwordHash, phone, company, logo key/path, role, verification, timestamps |
| `projects` / `Project` | id, active, public flag, ownerId, name, description, readme, difficulty, tags, languages, category, archive key, tests, Dockerfile path, estimated minutes, LLM options, status, thumbnail, order, indexing status, timestamps |
| `project_sessions` / `ProjectSession` | id, active, userId, userRole, projectId, name, description, base archive key, tests, Dockerfile path, status, LLM options, elapsedSeconds, timestamps, submittedAt |
| `terminal_sessions` / `TerminalSession` | id, active, sessionId, userId, containerId/name, status, creation/activity timestamps |
| `project_access` / `ProjectAccess` | id, active, recruiterProjectId, userEmail, OTP/verification state, granted/started/last-access timestamps |
| `video_recordings` / `ScreenRecording` | id, active, recruiter/project/email relationship, chunk/storage information, state, timestamps, duration/size |
| `user_llm_settings` / `UserLLMSettings` | id, active, project, email, provider/model, encrypted API/secret keys, endpoint, capabilities, token limit, recording flag, timestamps |
| chat session collection / `ChatSession` | id, active, projectId, user identity, message list, timestamps |
| interview chat collection / `InterviewChat` | id, projectId, candidate email, sender, message, timestamp |

Do not rely on outdated names such as `files` or `containerId` in `ProjectSession`; the current model stores archive/session metadata and Docker state separately in `TerminalSession`.

## 10. Identity, roles, and token behavior

- Main business roles: `PRACTICE`, `RECRUITER`, `TENANT_ADMIN`.
- `ADMIN`, `CANDIDATE`, and limited `ONBOARDING` authorities are also emitted/used even though `UserRole` does not enumerate all of them.
- JWTs include the account identifier as subject plus email/role claims as required by flow.
- Candidate JWT subject is the candidate email.
- Tenant onboarding uses a limited `ONBOARDING` token; initial tenant data can exist before password completion.
- Passwords are hashed and must never be logged or returned.
- Profile update names are trimmed and constrained to 2–120 characters.
- Practice and recruiter profile reads/updates use `/api/auth/me`; tenant admins use `/api/tenant-admin/me`; platform admins use admin-user APIs.
- `AuthService.getCurrentUser` is not the tenant-profile path; tenant behavior remains inside the tenant controller/service flow.

## 11. Project and assessment lifecycle

1. An admin creates a public template or a recruiter creates an owned assessment project.
2. Source is stored as a local ZIP referenced by `projectS3Key`, despite the legacy S3-oriented field name.
3. A practice user starts a `ProjectSession`, which snapshots project metadata, tests, Dockerfile path, LLM options, and timer state.
4. File reads/writes operate on the stored archive and/or running execution container depending on service path.
5. Execution uses configured test cases (`http`, `file_exists`, or `command`) and separates public and private result visibility.
6. Timer updates persist `elapsedSeconds`.
7. Submit changes status and records submission time.
8. Recruiter candidate access is represented separately by `ProjectAccess` and OTP-based login.

Ownership must be checked from the authenticated identity, never accepted from a request body. Recruiter project services normally resolve projects by both ID and owner; practice sessions normally check `userId`.

## 12. Docker terminal and preview architecture

- `DockerTerminalService` talks to the local Docker socket.
- It chooses or builds/pulls an image, creates a TTY container, opens stdin/stdout/stderr, and uses `/workspace`.
- Containers expose ports `3000`, `5173`, `8080`, and `4200`, mapped to random host ports.
- Host configuration applies `docker.memory-mb` converted to bytes, `docker.cpu-quota`, bridge networking, and no auto-remove.
- Template archives are extracted into `/workspace` when the image is not already a prebuilt Mutex template image.
- Terminal session metadata is persisted separately from the project session.
- A scheduled cleanup runs every five minutes and stops/removes sessions inactive beyond `docker.idle-timeout-minutes`.
- Preview proxy looks up the running terminal session and forwards to the selected mapped host port.
- The terminal command gate is a first-token allowlist plus recruiter approval flow. Its allowlist includes powerful programs such as package managers, Git, and `rm`; it is not a complete sandbox or authorization boundary.
- Container network mode is currently `bridge`, not network isolation. The configuration default described as `none` is not what container creation applies.
- Preview ownership/role verification contains a TODO and is not complete.

## 13. AI architecture

- `LlmApi` defines a provider abstraction.
- `LlmApiFactory` selects OpenAI, Claude, Gemini, or configured compatible behavior.
- `LlmModelFetchService` discovers provider models for recruiter configuration.
- Recruiter/user settings store provider, model, endpoint, capabilities, max tokens, and encrypted credentials.
- `AiChatService` streams generated chunks and persists chat history.
- `CodeIndexingService` splits/indexes project code; Redis stores short-lived code chunks/index data.
- OpenAI embedding configuration is present, including the `text-embedding-3-small` model.
- MCP client/tool mapping exists, but some context/tool-response paths contain TODO/null behavior and are incomplete.
- The frontend currently calls an obsolete `GET /api/chat/{projectId}/stream`; the backend implements `POST .../message` SSE.

## 14. Redis, Kafka, email, and storage

### Redis

- OTP keys follow `otp:{purpose}:{email}`.
- OTP length defaults to six digits; expiry defaults to ten minutes.
- Successful verification deletes the OTP.
- Redis also supports code-index chunk data.
- Runtime connects to Aiven Redis/Valkey through TLS using injected host, port, username, password, and database configuration.
- Database index defaults to `0`; no local Redis fallback remains in `application.properties`.

### Kafka

Configured topics are:

- `terminal.output` — 2 partitions.
- `code.execution` — 2 partitions.
- `execution.result` — 2 partitions.
- `recording.chunk` — 2 partitions.
- `otp.email` — 1 partition.

The present audit found configuration/topic beans but no active producer/consumer business pipeline. Treat Kafka-backed processing as configured infrastructure, not a delivered event-driven feature.

- Kafka connectivity uses Aiven SASL over TLS. `SCRAM-SHA-256` is the default mechanism, and the project CA is loaded as a PEM truststore.
- Topic declarations specify partition counts but no longer force replication factor `1`; the managed broker's replication policy is authoritative.
- The selected Aiven service plan enforces a maximum of two partitions per user topic. Application declarations must stay within that limit unless the service plan changes.
- `spring.kafka.admin.fail-fast=true` makes invalid authentication, CA, or broker configuration visible during startup.

### Email

- Spring Mail settings come from environment variables.
- OTP mail work is moved to bounded-elastic execution where implemented.
- Never document live SMTP credentials or OTP values.

### Local storage

`LocalStorageService` currently replaces an S3 implementation and stores beneath service-local `storage/`:

```text
storage/projects/{projectId}.zip
storage/skills/{id}.zip
storage/logos/{id}{extension}
storage/recordings/{projectId}/{safeEmail}/{chunk}.webm
```

`WebConfig` exposes public logo resources under `/api/public/logos/**`. ZIP reads/rewrites and filesystem access are blocking work; they must be bounded and path-normalized. Some current paths still perform blocking operations in reactive flows or swallow low-level exceptions.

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
- `REDIS_HOST`, `REDIS_PORT`, `REDIS_USERNAME`, `REDIS_PASSWORD`, `REDIS_DATABASE`, and `REDIS_SSL_ENABLED`.
- `KAFKA_BOOTSTRAP_SERVERS`, `KAFKA_USERNAME`, `KAFKA_PASSWORD`, `KAFKA_SECURITY_PROTOCOL`, `KAFKA_SASL_MECHANISM`, `KAFKA_SSL_TRUSTSTORE_LOCATION`, and `KAFKA_SSL_TRUSTSTORE_TYPE`.
- JWT secret and expiration.
- encryption key.
- SMTP host, port, username, password, and sender settings.
- OpenAI/provider endpoints, keys, models, and embedding settings.
- Docker socket/host, memory MB, CPU quota, idle timeout, and intended network configuration.
- OTP expiry and length.
- `SERVER_PORT`.

Never paste `.env` values into anchors, source, test fixtures, commits, or logs. The repository currently contains development fallbacks for JWT/encryption secrets; these are unsafe for production and must be replaced by required secret injection and startup validation.

The local `.env` is ignored and must remain untracked. `.env.example` is the tracked shell-compatible template and contains placeholders only. The repository previously tracked `.env` because `.gitignore` was encoded as UTF-16 and Git did not apply its rule; removing the file from the current index does not remove earlier values from Git history, so every credential that appeared there must be rotated and any history rewrite must be a separate coordinated operation.

## 16. Cross-service API contract mismatches

The sibling `mutex-web-service` currently expects several routes or methods that this backend does not implement:

- Recruiter signup under `/api/auth/signup/recruiter`.
- AI `GET /api/chat/{id}/stream` instead of backend `POST /message` SSE.
- Project-level AI settings under `/api/projects/{id}/llm-settings`.
- Recruiter upload at `/api/recruiter/projects/upload` instead of `/{projectId}/upload`.
- Project archive and share-link routes.
- `PUT` for recruiter LLM settings instead of backend `POST`.
- Browser `EventSource` cannot attach the normal Authorization header expected by the protected terminal-notification SSE endpoint.

Do not mask these discrepancies in documentation. Any repair must update both repositories or provide an explicitly versioned compatibility endpoint.

## 17. Verification surface

- Compile: `cd main && ./mvnw -q -DskipTests compile`.
- Tests: `cd main && ./mvnw test`.
- Existing tests include application context, terminal WebSocket handler, and Docker terminal service tests.
- Shell syntax, Maven compile, Git/Docker exclusion of `.env`, placeholder-only `.env.example`, tracked secret/encoded-CA scans, temporary-certificate cleanup, and launcher validation pass. Aiven Redis/Valkey completed verified TLS, authentication, and `PONG`; Aiven Kafka completed CA verification and SASL login; topic initialization succeeded after respecting the two-partition plan limit.
- `./run.sh` started the local JVM on port `8080`, `/health` returned `200 UP`, and health remained `UP` after the old local Redis/Kafka/ZooKeeper containers were stopped.
- An already-running Mutex JVM owned port 8080 and returned `200 UP` from `/health`; it was not stopped or duplicated merely to retest the launcher.
- Full tests are not currently a reliable green gate on the audited Oracle JDK 21 machine: Mockito inline/Byte Buddy self-attachment fails, and the context test can fail when `MONGODB_URI` is missing or invalid.
- For endpoint work, verify security status, validation, response shape, owner isolation, and sibling frontend usage.
- For Docker work, verify cleanup, port mapping, resource limits, session ownership, and failure cleanup.
- For streaming work, verify connection authentication, cancellation, reconnect behavior, and resource release.

## 18. Known debt and risk register

### Critical

- WebSocket paths are permitted and handlers do not authenticate the supplied token or enforce project/session ownership.
- Preview proxy ownership/role enforcement is incomplete.
- Development fallback JWT and encryption secrets are unsafe if deployed.

### High

- Frontend/backend route and method drift listed above breaks several workflows.
- Terminal command approval is not a strong sandbox; container networking is bridge-enabled.
- SSE authentication does not match browser `EventSource` limitations.
- Interview chat is generally authenticated but lacks clearly centralized project/candidate ownership enforcement.

### Medium

- Kafka topics are configured without an implemented producer/consumer workflow.
- Reactive flows contain blocking ZIP/Docker calls, `.block()`, and manual `.subscribe()` patterns requiring audit.
- Local storage still uses legacy S3 naming and has inconsistent error propagation.
- User role representation is fragmented across enum and free-form strings.
- API envelope/error behavior is not completely uniform.
- Templates are named public but not explicitly public in security rules.
- AI context/MCP paths are partial.
- Full tests are environment-sensitive.
- `DockerTerminalService.java.patch` is a stray source-tree artifact and should be reviewed then removed in a dedicated cleanup.

## 19. Change-routing guide

| Change | Start here | Also inspect |
|---|---|---|
| Login/JWT/roles | `auth`, `SecurityConfig` | frontend auth store/client, every role matcher |
| Profile behavior | auth or tenant/admin controller | profile DTOs, frontend shell/modal |
| Practice session | `project` | execution, terminal, frontend IDE/store |
| Recruiter project | `recruiter`, `project` | local storage, access, recordings, frontend service |
| Tenant workflow | `tenant` | recruiter ownership, onboarding token, frontend tenant pages |
| Admin workflow | `admin` | multipart storage, frontend admin API/routes |
| Terminal/preview | `terminal`, `DockerTerminalService` | Docker config, WS/SSE security, frontend terminal |
| AI | `ai`, recruiter LLM settings | encryption, provider configs, frontend copilot |
| Recording | `recruiter`, storage | security exceptions, frontend recorder |
| Infrastructure | `run.sh`, `.env.example`, ignored `.env`, properties | all anchor startup references and managed-service policy |

## 20. Documentation maintenance rule

When behavior changes, update the relevant code, tests, frontend/backend contract, and every affected anchor in the same task. `Architecture.md` describes what exists; `Design.md` defines implementation standards; `PRD.md` defines user-visible requirements; `Phases.md` tracks status and sequence; `Rules.md` defines non-negotiable working constraints; `Memory.md` provides the next-session handoff.

## Last audited

2026-07-19
