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
- Kafka must be an external Aiven SASL/TLS endpoint with injected username/password and the Aiven project CA encoded in ignored `.env`.
- The local JVM needs Docker socket access because terminal/test execution creates dynamic containers.
- No local Redis, Kafka, or ZooKeeper container is part of `./run.sh` or Spring startup.
- If port 8080 is occupied, inspect the listener and stop only the identified stale Mutex backend process. Do not edit the server port as a workaround.

## 3. Why `run.sh` exists and what must remain true

The user explicitly changed the runtime contract: one command starts the backend on the laptop and connects to managed Atlas/Aiven services; Redis, Kafka, and ZooKeeper must not run in local dependency containers.

`run.sh` currently:

- resolves its own directory, so it is safe from other working directories;
- uses `set -a` to source and export the trusted shell-compatible root `.env`;
- sources and exports only the ignored `.env`, which is the single source for all local Atlas/Aiven runtime values;
- validates required configuration names without displaying values;
- rejects localhost/container Redis and Kafka endpoints;
- requires Redis TLS, Kafka `SASL_SSL`, and base64-encoded Aiven Kafka CA content;
- decodes the CA into a mode-`600` temporary PEM, exports its absolute path, unsets the encoded value before Maven, and cleans the file on launcher exit;
- performs no Docker Compose or dependency-container action;
- runs `./mvnw spring-boot:run` from `main/` as a foreground child so the launcher exit trap can clean the temporary CA.

Do not restore repository Redis/Kafka/ZooKeeper Compose files or Spring Boot Compose integration unless the user explicitly reverses the managed-service decision. Dynamic IDE execution containers remain separate and still use Docker Java.

## 4. Current delivered capability map

### Authentication and identity

- Practice learner signup, login, email verification, and OTP resend.
- Recruiter login.
- Tenant-admin login.
- Candidate OTP issuance and candidate login.
- JWT Bearer authentication through a custom WebFlux filter.
- Role-based route matchers for admin, tenant admin, recruiter, practice, and candidate domains.
- Current-profile reads.
- Display-name updates for practice/recruiter through `/api/auth/me` and tenant admin through `/api/tenant-admin/me`.
- Admin-user management and admin profile retrieval.

### Practice experience

- Active template listing/detail.
- Project-session creation and listing.
- Owned session detail, file read/write, tree, ZIP download, timer persistence, and submit.
- Test execution endpoint.
- Docker-backed terminal and preview foundations.
- AI chat history/message/index foundations.

### Recruiter experience

- Owned project creation, generation, listing, detail, update, deletion.
- Existing-project ZIP upload and archive file editing.
- Test-case update/delete.
- Candidate sharing/access list/revocation.
- Provider model fetch and per-candidate/project LLM settings.
- Recording upload/view/list/finalization endpoints.
- Terminal approval notifications and interview chat foundations.

### Tenant and platform administration

- Tenant self-profile, recruiter list/create/delete, and onboarding completion.
- Platform-admin login and admin-user CRUD.
- Admin project/template CRUD, ZIP/file management, AI generation, activation toggle, and tests.
- Platform recruiter and tenant-admin management, including tenant-logo multipart handling.

### Infrastructure/integrations

- Reactive MongoDB and Redis.
- OTP and code-index data in Redis.
- Kafka broker/topic configuration.
- Spring Mail.
- Local ZIP/logo/recording storage.
- Docker Java container lifecycle.
- OpenAI/Claude/Gemini adapter structure and MCP foundation.
- REST, SSE, terminal WebSocket, screen/WebRTC signalling relay, and preview proxy transports.

## 5. Recent work and decisions to preserve

- The local development model now runs only the Spring Boot JVM locally and uses MongoDB Atlas, Aiven Redis/Valkey, and Aiven Kafka.
- Repository Compose definitions for Redis/Kafka/ZooKeeper and the Spring Boot Compose runtime dependency were removed.
- `run.sh` is the canonical launcher: export trusted `.env`, validate external TLS/SASL configuration without printing values, materialize the Kafka CA temporarily, then run Maven and clean the temporary file.
- Kafka topic declarations no longer force the local-only replication factor `1`; Aiven controls replication.
- The active Aiven plan allows at most two partitions per user topic. The four formerly three-partition declarations were reduced to two; `otp.email` remains one partition.
- The supplied Kafka endpoint presented an Aiven project CA, which the default laptop trust store rejected. The CA is now stored as `KAFKA_CA_CERT_BASE64` in ignored `.env`; TLS verification must never be disabled.
- Aiven Redis/Valkey and Kafka details are consolidated in ignored `.env`; the former `.aiven/runtime.env` and `.aiven/kafka-ca.pem` files and directory were removed after exact value/certificate comparison.
- The launcher-generated temporary Kafka CA is verified as PEM and passed to Kafka as a PEM truststore. Kafka TLS/SASL login and Redis TLS authentication were previously verified.
- Root `.gitignore` and `.dockerignore` exclude `.env`; tracked-file scans must contain no Aiven password, credential-bearing Redis URI, or encoded CA value.
- A stray standalone Unicode combining mark (`U+0309`) was found on local `.env` line 20 and made Bash report `command not found`. It was removed without changing any assignment, and both `bash -n .env` and a non-printing Bash source/required-key validation now pass. Preserve the valid-assignment-only rule when editing `.env`.
- The repository's `.gitignore` was malformed UTF-16, so Git ignored its apparent `.env` rule and the secret file was tracked. It has been converted to UTF-8, `.env` is removed from the current index but preserved locally, and a placeholder-only `.env.example` now documents the supported keys.
- Historical `.env` revisions remain in Git history. All Mongo, JWT, AWS, OpenAI, mail, encryption, and other credentials that were ever real in that file must be rotated; history rewriting is intentionally not performed as part of a normal launcher change.
- A previous port-8080 conflict was treated correctly as a stale-process issue; configuration was not changed to hide it.
- Profile display-name updates were added to support the frontend account menu/edit-profile modal.
- `/api/auth/me` remains an authenticated exact matcher before the broad public `/api/auth/**` matcher.
- Tenant profile output is sanitized and must never expose `passwordHash`.
- Anchor files are being converted into detailed durable manuals so future sessions retain implementation, design, and risk context.
- The sibling frontend now uses the descriptive document title `Mutex — Real-world coding, proven talent` and generates its PNG/ICO/touch/manifest icon set only from frontend `src/assets/logo.png`.
- The frontend live server returned byte-verified generated icon files, but the user's target browser continued showing a stale favicon; the user chose to defer further cache investigation.
- Product browser identity is frontend-owned. Do not add backend favicon routes, change backend ports/CORS, or reuse tenant-logo storage to address that client-cache behavior.
- The backend source/runtime remains unchanged by the browser-identity work; this handoff updates documentation only.
- The sibling frontend's five pending deletions were audited as unused legacy/static artifacts, not active product assets. Its production build passes, its live Vite HTML is current, and its full lint remains the documented pre-existing 116-error/17-warning baseline.
- Cross-service verification after the frontend cleanup: backend `/health` remains `200 UP` on port `8080` with Aiven Redis/Kafka, and no backend credential or CA file entered the frontend repository.

## 6. API facts future work must remember

- Local API base: `http://localhost:8080`.
- Standard auth transport: `Authorization: Bearer <token>`.
- AI streaming is `POST /api/chat/{projectId}/message` with SSE, not `GET /stream`.
- Recruiter ZIP upload requires an existing ID: `POST /api/recruiter/projects/{projectId}/upload`.
- Recruiter LLM-setting save uses `POST /api/recruiter/projects/{projectId}/settings/llm/{email}`.
- There is no recruiter-signup endpoint under `/api/auth/signup/recruiter`.
- There is no backend implementation for the frontend's current archive/share-link/project-level-LLM-settings helpers.
- The native browser `EventSource` client cannot attach the Bearer header required by protected terminal-notification SSE.
- `/api/templates` currently falls through to authentication despite public-template semantics.
- Recording upload/upload-url/complete routes have special authenticated matcher exceptions before the recruiter wildcard.

## 7. Persistence facts future work must remember

- Main collections: `admin_users`, `practice_users`, `recruiter_users`, `tenant_users`, `projects`, `project_sessions`, `terminal_sessions`, `project_access`, `video_recordings`, `user_llm_settings`, chat sessions, and interview chats.
- Soft deletion/filtering commonly uses integer `active`.
- Recruiter ownership is `Project.ownerId`.
- Tenant/recruiter relationship is `RecruiterUser.tenantId`.
- Practice session ownership is `ProjectSession.userId`.
- Docker/container data belongs in `TerminalSession`, not `ProjectSession`.
- `ProjectSession` holds archive/project/test/timer/LLM snapshot state and submission status.
- `projectS3Key` is a legacy name; data currently comes from `LocalStorageService`.
- LLM API/secret values are stored encrypted; responses must never return decrypted values.

## 8. Docker/session facts future work must remember

- Execution containers use `/workspace`, TTY, attached streams, bridge network, memory limit, CPU quota, and random host mappings for ports 3000, 5173, 8080, and 4200.
- Prebuilt template images are treated differently from archive-extracted generic images.
- Scheduled cleanup runs every five minutes and expires idle sessions using configured minutes.
- Managed data infrastructure and dynamic local execution containers are separate ownership domains.
- `docker.network-mode=none` may exist as a property, but current container creation explicitly uses `bridge`; do not claim network isolation.
- The command allowlist includes powerful tools and `rm`; command approval is not a real sandbox.
- Preview forwarding resolves a mapped host port from the active terminal container.

## 9. Verification baseline

- `cd main && ./mvnw -q -DskipTests compile` passed in the 2026-07 audit.
- Previous local-container verification is obsolete after the Aiven migration.
- `bash -n run.sh`, placeholder `.env.example` syntax, Git/Docker exclusion of `.env`, tracked credential scans, `git diff --check`, Maven compile, and launcher rejection of incomplete/local configuration pass.
- The single-`.env` launcher decoded `KAFKA_CA_CERT_BASE64` into a mode-`600` temporary PEM, completed Aiven Kafka SASL/TLS login, started Tomcat on `8080`, and returned `UP` from `/health`. The pre-migration JVM was stopped before the final run; stopping the verified launcher removed its exact temporary CA file and left application ports free.
- Aiven Redis/Valkey TLS, authentication, and `PING` are verified.
- Aiven Kafka CA verification and SCRAM-SHA-256 SASL login are verified. Initial topic creation exposed the plan's two-partition maximum; declarations were corrected and the subsequent startup succeeded.
- `./run.sh` started the JVM on port `8080`; `/health` returned `200 UP` before and after stopping the legacy local Redis, Kafka, and ZooKeeper containers. The process was intentionally left running for the user.
- Port 8080 was already owned by a Java process whose classpath and entry point identify this repository's Mutex backend; `GET /health` returned `200` with status `UP`. That live user process was preserved, so a second end-to-end launcher instance was intentionally not started.
- Existing test classes cover application context, terminal WebSocket handler, and Docker terminal service.
- `./mvnw test` is not currently green in the audited environment:
  - Mockito inline/Byte Buddy cannot self-attach on the Oracle JDK 21 setup.
  - The context test can fail with absent/invalid `MONGODB_URI`.
- Treat compile success as only a syntax/wiring signal, not proof of authorization or integration correctness.
- For API work, test happy, invalid, unauthenticated, wrong-role, wrong-owner, inactive, and downstream-failure paths.
- For WebSocket/SSE/preview work, test handshake authentication, ownership, cancellation, reconnect, and cleanup.
- For Docker work, test partial failure cleanup and verify no orphan container remains.

## 10. Critical unresolved security issues

These must be carried into every relevant task and must never be described as completed behavior:

1. `/ws/**` is permitted and terminal/screen handlers do not validate the frontend's token query parameter.
2. Terminal WebSocket does not reliably bind the socket principal to project/session ownership.
3. Screen signalling accepts identity/routing values without verified authentication and ownership.
4. WebSocket CORS/origin handling is wildcard-based.
5. Preview proxy has an ownership/role TODO and can resolve an active terminal session without a complete authorization gate.
6. JWT and encryption configuration include hardcoded development fallbacks that are unsafe for deployment.
7. Interview chat does not have clearly centralized project/candidate authorization beyond generic authentication.

Highest-priority production work is to close these boundaries before adding more terminal/screen/preview functionality.

## 11. Other known technical debt

### Cross-service contract drift

- Frontend recruiter signup helper has no route.
- Frontend AI stream method/path differs from backend.
- Frontend AI request typing differs between normal and streaming calls.
- Frontend project-level LLM settings routes do not exist.
- Frontend recruiter upload, archive, share-link, and settings methods do not match backend routes/methods.
- Terminal-notification SSE token transport is incompatible with native `EventSource`.

### Reactive and integration debt

- Blocking ZIP/filesystem/Docker operations are not uniformly isolated on bounded elastic.
- Some service code uses `.block()`, latches, or manual `.subscribe()`.
- Local storage sometimes swallows exceptions or uses provider-specific legacy naming.
- Kafka topics exist, but no active producer/consumer business pipeline was found.
- MCP/context/tool response behavior is partial and contains TODO/null paths.
- Provider endpoint/credential and tool execution hardening needs deeper threat review.

### Model/API debt

- `UserRole` does not enumerate every role string used in tokens/security.
- API response/error shapes and delete statuses are not completely uniform.
- Public template naming and actual security differ.
- Chat/recording growth and retention need explicit bounds.
- ZIP/file/recording size and expansion constraints need full audit.
- `DockerTerminalService.java.patch` is a stray artifact next to source and should be handled in a dedicated cleanup, not casually deleted during unrelated work.

### Test/operations debt

- Repair JDK 21 Mockito test compatibility.
- Make context tests independent of live/valid Atlas configuration.
- Add controller/security tests for every role and owner boundary.
- Add authenticated WebSocket/preview tests after security repair.
- Improve readiness/metrics and cleanup observability.

## 12. Next recommended priorities

1. Authenticate WebSocket handshakes and enforce terminal/screen project ownership.
2. Enforce preview-proxy ownership and port allowlists.
3. Remove deployable fallback secrets and validate required secret configuration at startup.
4. Align frontend/backend API contracts, including AI streaming and recruiter settings/upload/share flows.
5. Choose a safe authenticated SSE transport for browser terminal notifications.
6. Fix the test harness so full Maven tests are a dependable gate.
7. Remove reactive blocking/manual subscription patterns and add timeouts/resource bounds.
8. Decide whether Kafka workflows will be implemented or the unused local dependency/config should be simplified.
9. Consolidate roles and normalize response/error schemas.
10. Add retention, size, and abuse limits for chat, archives, recordings, OTP, AI, and containers.

## 13. Change-routing memory

- Auth/profile/JWT: `auth/**`, `SecurityConfig`, frontend `authStore` and `authService`.
- Practice project/session: `project/**`, execution/terminal services, frontend practice/editor services.
- Recruiter projects/access/settings/recordings: `recruiter/**`, local storage, frontend `recruiterService`.
- Tenant: `tenant/**`, recruiter repository, frontend tenant service/pages.
- Admin: `admin/**`, logo/project storage, frontend admin API/routes.
- Terminal/preview: `terminal/**`, Docker configuration, frontend terminal/preview clients.
- AI: `ai/**`, encrypted recruiter settings, frontend copilot.
- Runtime: root `run.sh`, `.env.example`, ignored `.env`, `application.properties`, `KafkaConfig`, and the launcher's temporary Kafka CA materialization.
- Product logo/title/favicon/manifest: sibling frontend `index.html`, `public/`, `scripts/generate-favicon.mjs`, and frontend anchors. Backend `/api/public/logos/**` remains tenant-logo-only.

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
- [ ] Update every affected anchor in both repositories.
- [ ] Commit only intended files; do not include unrelated user changes.

## 15. Documentation truth rule

If source and an anchor differ, inspect history and runtime configuration, then update the anchor to the verified current truth. Do not silently erase known debt. Do not write aspirations in the delivered-feature sections. Do not copy secret values. Use dates and concrete route/file names so the next session can resume without rediscovery.

## Last audited

2026-07-19
