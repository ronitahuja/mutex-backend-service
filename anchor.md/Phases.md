# Backend Delivery Phases and Status

This roadmap records what is delivered, partial, blocked by debt, and next. A phase is not “complete” merely because classes or endpoints exist; its security, ownership, failure, test, and frontend-compatibility gates must also pass.

Status vocabulary:

- **Delivered**: usable implementation exists and its core contract is present.
- **Partial**: meaningful implementation exists, but important product/security/quality requirements remain.
- **Planned**: not meaningfully implemented.
- **Blocked for production**: must not be treated as production-ready until listed gates pass.

## Phase 0 — Repository and local runtime foundation

**Status: Delivered and verified for local development with managed services**

Delivered:

- Java 21 / Spring Boot 3.3.5 Maven application in `main/`.
- Reactive MongoDB, Redis, WebFlux, security, validation, mail, Kafka, Docker, and OpenAPI dependencies.
- Local laptop-hosted Spring Boot process on port 8080.
- Root `run.sh` that exports trusted shell-compatible `.env`, validates external service/TLS requirements without printing values, rejects local Redis/Kafka endpoints, materializes the encoded Kafka CA temporarily, runs Maven, and cleans the temporary file.
- UTF-8 `.gitignore` that actually ignores local `.env`, plus a tracked placeholder-only `.env.example` configuration contract.
- `.env` excluded from both Git and Docker build contexts so runtime credentials and encoded Kafka CA material remain local-only.
- Aiven Redis/Valkey TLS and Aiven Kafka SASL/TLS property mapping.
- Single ignored `.env` contract for all Atlas/Aiven values and `KAFKA_CA_CERT_BASE64`; the former `.aiven/` override/certificate directory is removed.
- Local Redis/Kafka/ZooKeeper Compose files and Spring Compose runtime integration removed.

Remaining:

- Add dependency-aware readiness and richer metrics.
- Document supported Docker/JDK versions in primary README if missing.
- Make startup validation reject insecure production secrets.
- Rotate every credential that appeared in previously tracked `.env` revisions; consider a coordinated history purge only after all consumers have rotated.
- Rotate provider credentials that were pasted into conversation or previously committed, then update only ignored local configuration.
- Add a safe diagnostic helper for an occupied port without auto-killing unrelated processes.

Gate:

- `./run.sh` starts only the local backend and successfully connects to configured Atlas/Aiven services from a clean configured checkout.

## Phase 1 — Authentication, OTP, and profile foundation

**Status: Partial**

Delivered:

- Practice signup, email verification, resend, and login.
- Recruiter and tenant-admin login.
- Candidate OTP issuance and login.
- Admin login.
- JWT generation/validation and WebFlux authentication context.
- Role-based HTTP matcher foundations.
- Current profile reads and display-name updates.
- Purpose-scoped Redis OTP keys with expiry/deletion.

Remaining:

- Consolidate all role values into one authoritative type.
- Remove unsafe JWT/encryption fallback secrets.
- Add OTP issuance/verification rate limits and attempt lockout.
- Define token revocation/refresh policy if required.
- Resolve/implement or remove frontend recruiter-signup expectation.
- Add comprehensive authentication/controller/security tests.
- Standardize anti-enumeration messages.

Production gate:

- No fallback secrets; all login/OTP/profile paths pass wrong-role/wrong-account/inactive tests.

## Phase 2 — Practice templates and project sessions

**Status: Partial to delivered for basic workflow**

Delivered:

- Template list/detail.
- Practice session create/list/detail.
- File content read/write, tree, download.
- Timer persistence and submission.
- Owner-oriented service queries.
- Session snapshot of tests, Dockerfile path, LLM options, and archive key.

Remaining:

- Decide and enforce whether templates are public or authenticated.
- Harden archive/path/size handling and error propagation.
- Define duplicate-session and post-submission mutation behavior.
- Add pagination for growing session lists.
- Add controller tests for other-user session isolation.
- Align frontend placeholder tabs/features with actual backend scope.

Gate:

- One practice user cannot read, edit, download, run, time, or submit another user's session.

## Phase 3 — Execution container and automated tests

**Status: Partial; blocked for production isolation**

Delivered:

- Docker Java connection and dynamic container lifecycle.
- TTY workspace containers with memory/CPU settings.
- Common preview port mapping.
- Project archive extraction.
- Terminal session persistence/activity tracking.
- Scheduled idle cleanup.
- HTTP/file-exists/command test concepts and structured execution result foundation.
- Public/private test distinction.

Remaining:

- Authenticate and owner-bind every terminal session.
- Replace bridge networking with a deliberate least-privilege network policy.
- Add non-root, capability, seccomp/AppArmor, PID, disk, read-only-root, and stronger timeout controls.
- Treat command approval as UX, not sandbox.
- Remove blocking/latch/manual subscription patterns from event-loop paths.
- Ensure every partial create/run failure removes its container/state.
- Add execution concurrency/rate/output limits.
- Test hidden result redaction.

Production gate:

- Independent security review proves user isolation and host protection; orphan/resource tests pass.

## Phase 4 — Terminal WebSocket, notifications, and preview

**Status: Foundation delivered; blocked for production security**

Delivered:

- Terminal WebSocket mapping/handler.
- Terminal input/output bridge foundation.
- Recruiter command-approval endpoint and SSE notification stream.
- Preview proxy to mapped container ports.
- Frontend integration foundations.

Remaining:

- Authenticate WebSocket handshake; current query token is not validated.
- Enforce account/project/session ownership on socket and preview.
- Restrict WebSocket origins.
- Design browser-compatible authenticated terminal-notification SSE.
- Validate frame/event size and rate.
- Define structured notification messages and reconnect policy.
- Harden proxy headers/method/body/timeout/port allowlist.
- Add WebSocket/preview authorization tests.

Production gate:

- Guessed session/project IDs provide no terminal, event, or preview access; origin and stream tests pass.

## Phase 5 — Recruiter project authoring and candidate access

**Status: Partial to delivered for core CRUD**

Delivered:

- Recruiter-owned project create/list/detail/update/delete.
- LLM-assisted project generation foundation.
- Existing-project ZIP upload.
- Archive tree/file read/write/delete.
- Test update/delete.
- Candidate share, access list, and revoke.
- Candidate OTP/login integration.

Remaining:

- Align frontend upload route with backend existing-ID contract.
- Implement or remove frontend archive/share-link expectations.
- Standardize create/upload transaction behavior.
- Strengthen ZIP validation, atomic writes, and resource bounds.
- Add ownership tests for every nested file/test/access route.
- Add audit/pagination/status rules.

Gate:

- Recruiter A cannot discover or mutate Recruiter B's project, file, test, grant, or candidate data.

## Phase 6 — AI chat, indexing, and LLM policy

**Status: Partial**

Delivered:

- Provider abstraction/factory for OpenAI, Claude, Gemini-compatible paths.
- Provider model-fetch endpoint.
- Project generation foundation.
- `POST /api/chat/{projectId}/message` SSE.
- Chat history read/delete.
- Code-index endpoint and Redis chunk foundation.
- Encrypted recruiter LLM setting model and read/save routes.
- Capability/max-token/recording-policy fields.
- MCP client/tool-mapper foundation.

Remaining:

- Align frontend AI stream method/path/body and LLM-setting routes/method.
- Enforce project/candidate policy consistently on chat/index.
- Complete or remove TODO/null MCP/context paths.
- Add provider SSRF controls, timeouts, cancellation, retry/output/token bounds.
- Make credential configuration write-only/safely masked.
- Add history/index retention and limits.
- Add adapter contract tests and stream cancellation tests.

Production gate:

- No credential/data cross-project leakage; one verified frontend-to-provider streaming path works under timeout/cancellation.

## Phase 7 — Recordings, proctoring, interview chat, and screen relay

**Status: Partial; blocked for production privacy/security**

Delivered:

- Recording metadata/chunk/upload/view/finalization endpoints.
- Candidate list and per-candidate recording list for projects.
- Service-local recording storage.
- Interview chat persistence/read/write foundation.
- Screen/WebRTC signalling relay mapping.

Remaining:

- Authenticate screen sockets and enforce recruiter-project/candidate-grant ownership.
- Enforce recording identity/ownership on every special security exception.
- Define consent, disclosure, retention, deletion, and maximum size/duration policy.
- Add safe range streaming or consistent view semantics.
- Bound chat history/message rate and derive sender from token.
- Add audit events without storing sensitive frame/message content in logs.
- Add end-to-end authorization and privacy tests.

Production gate:

- Formal privacy policy and technical controls pass; no cross-candidate recording/chat/screen access is possible.

## Phase 8 — Tenant administration

**Status: Delivered for basic management; hardening remaining**

Delivered:

- Tenant login and onboarding completion.
- Tenant current-profile read/update.
- Tenant-scoped recruiter list/create/delete.
- Tenant logo/storage foundation through platform admin multipart flows.
- Token-derived tenant ownership in management workflow.

Remaining:

- Add complete cross-tenant isolation tests.
- Tighten onboarding token expiry/reuse/error handling.
- Harden logo MIME/size/path processing.
- Define recruiter invitation/password lifecycle and audit.
- Add pagination/status/recovery behavior.

Gate:

- Tenant A cannot list, create into, update, or delete resources owned by Tenant B.

## Phase 9 — Platform administration

**Status: Partial to delivered**

Delivered:

- Admin authentication and admin-user CRUD.
- Template/project CRUD, activation toggle, source upload/tree/content, tests.
- AI generation foundation.
- Recruiter list/create/delete.
- Tenant-admin list/create/update with logo multipart data.

Remaining:

- Add route/page compatibility for all frontend admin navigation, including the currently missing frontend `/admin/projects/new` route.
- Add admin audit trail and actor attribution consistently.
- Define deletion/recovery rules and protect necessary admin accounts.
- Add pagination/search/filtering for growing datasets.
- Standardize multipart validation and errors.
- Add admin authorization/controller tests.

Gate:

- All admin mutations require a valid active `ADMIN` token and return sanitized data.

## Phase 10 — Messaging and asynchronous processing

**Status: Configuration only**

Delivered:

- Aiven Kafka SASL/TLS configuration and topic beans for terminal output, execution, result, recording chunks, and OTP email.
- Broker-default topic replication rather than a hardcoded local single replica.
- Topic partition declarations capped at two to match the active Aiven service-plan limit; `otp.email` remains single-partition.

Not delivered:

- Confirmed business producers/consumers.
- Versioned schemas, keys, idempotency, retries, dead letters, observability, and lag handling.

Decision required:

- Either implement a concrete asynchronous use case end-to-end or remove unnecessary managed Kafka cost/complexity. Do not claim Kafka-driven behavior while only topics exist.

## Phase 11 — API consistency and cross-service alignment

**Status: Required next stabilization phase**

Work items:

- Resolve recruiter signup expectation.
- Align AI message route/method/request/stream parser.
- Align recruiter upload path and lifecycle.
- Align LLM-setting path/method.
- Decide/archive/share-link endpoints.
- Repair authenticated browser SSE transport.
- Standardize response envelope, status codes, and error bodies.
- Consolidate role types.
- Update frontend route protection and service typings.
- Generate/validate an OpenAPI-based contract where practical.

Documented boundary already established:

- Mutex document title, favicon/ICO/touch icons, manifest, and canonical product logo remain frontend-owned static assets; tenant-logo APIs are a separate backend concern.
- The user's stale browser favicon observation does not require a backend endpoint or runtime/configuration change.
- The frontend's audited legacy-asset cleanup preserved its canonical logo/generated icons, passed its production build, and required no backend API change; backend health remained `UP`.

Gate:

- Every frontend service call maps to an implemented documented backend contract and is covered by a smoke/contract test.

## Phase 12 — Test, security, and production-readiness gate

**Status: Not complete**

Work items:

- Repair Mockito inline/Byte Buddy JDK 21 compatibility.
- Isolate context tests from a live Mongo URI.
- Add REST security/ownership matrix tests.
- Add WebSocket/SSE/preview authentication tests.
- Add archive traversal/ZIP-bomb and recording-size tests.
- Add Docker resource/orphan/cancellation tests.
- Add LLM secret/SSRF/timeout tests.
- Add rate limits and abuse tests.
- Add readiness, structured correlation, metrics, and alerts.
- Remove insecure secret fallbacks.
- Review/remove stray `DockerTerminalService.java.patch` in a dedicated cleanup.

Production gate:

- Compile, full tests, frontend build, contract smoke tests, threat model, and security-critical integration tests all pass in CI-like conditions.

## Current priority order

1. WebSocket and preview authentication/ownership.
2. Required secret configuration and origin restrictions.
3. Cross-service API contract alignment, especially AI/upload/LLM/SSE.
4. Reliable JDK 21 test harness and authorization coverage.
5. Docker sandbox and reactive blocking cleanup.
6. Recording/chat privacy and retention controls.
7. Archive/storage limits and atomicity.
8. Role/API consistency.
9. Decide/implement Kafka use.
10. Broader observability and production operations.

## Phase update rule

When work changes a phase:

- move only verified behavior into Delivered;
- keep remaining limitations beside it;
- add the exact validation/test gate;
- update `Architecture.md`, `Memory.md`, `PRD.md`, and any frontend anchors affected;
- do not mark a security-sensitive phase complete from happy-path manual testing alone.

## Last audited

2026-07-19
