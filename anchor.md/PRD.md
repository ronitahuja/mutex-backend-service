# Backend Product Requirements Document

## 1. Purpose

The Mutex backend supplies identity, authorization, persistence, project/session lifecycle, code execution, AI assistance, recruiter assessment management, tenant administration, platform administration, proctoring data, and live collaboration APIs for the Mutex web application. It must support multiple user roles without leaking records across users, recruiters, or tenants.

This PRD describes required product behavior. `Architecture.md` records current implementation, `Design.md` records engineering standards, and `Phases.md` separates delivered, partial, and future work.

## 2. Product objectives

1. Let learners start realistic project tasks, edit/run/submit work, and keep session state.
2. Let recruiters author assessments, control candidate access, evaluate work, configure AI policy, and review recordings.
3. Let candidates enter an assigned assessment through a limited OTP identity.
4. Let tenant administrators manage recruiters belonging only to their organization.
5. Let platform administrators manage templates, platform users, recruiters, and tenant administrators.
6. Provide isolated, resource-bounded execution and preview environments.
7. Provide provider-configurable AI assistance without disclosing credentials.
8. Run locally with one command: a laptop-hosted backend connected securely to managed Atlas and Aiven data services.

## 3. Product principles

- Server authorization is authoritative.
- User and tenant isolation takes priority over convenience.
- Candidate/private evaluation data stays private.
- Long-lived secrets and raw credentials never reach browser responses.
- Execution, AI, storage, and recording workloads have explicit resource limits.
- The backend contract and frontend consumer change together.
- Partial or insecure foundations are not labeled production-ready.
- Local development is reproducible and does not require a backend container.

## 4. Personas and roles

### Practice learner (`PRACTICE`)

Signs up, verifies email, logs in, browses templates, creates sessions, edits files, runs tests, uses allowed AI support, persists time, downloads, and submits.

### Assessment candidate (`CANDIDATE`)

Receives an assessment invitation/OTP, logs in with limited identity, works only on granted projects, uses only configured AI capability, may share screen/record when required, and cannot access general learner or recruiter data.

### Recruiter (`RECRUITER`)

Creates and maintains owned assessment projects, uploads source, edits tests, grants/revokes candidate access, configures per-candidate AI/recording policy, monitors allowed activity, communicates with candidates, and reviews recordings/results.

### Tenant administrator (`TENANT_ADMIN`)

Completes onboarding, manages own organization profile and logo, and creates/lists/removes only recruiters in the same tenant.

### Platform administrator (`ADMIN`)

Manages public templates, platform admin accounts, recruiters, tenant administrators, logos, tests, ordering/status, and AI-assisted content authoring.

### Onboarding principal (`ONBOARDING`)

A short-lived, purpose-limited identity that can complete tenant setup but cannot access normal tenant APIs.

## 5. Core entities

- Account: practice, recruiter, tenant admin, or platform admin identity.
- Project/template: reusable coding task definition, source archive, metadata, test cases, runtime definition, and AI options.
- Project session: one user's mutable work/timer/submission record derived from a project.
- Project access: recruiter-to-candidate grant and verification state.
- Terminal session: Docker container lifecycle and activity binding.
- Test suite/result: public and private automated evaluation behavior.
- LLM setting: provider/model/capabilities/limits and encrypted credentials for a project/candidate.
- Chat session: scoped AI conversation history.
- Interview chat: project/candidate/recruiter communication.
- Screen recording: candidate recording chunks, metadata, completion, and review relationship.
- Tenant: organization-level boundary represented by tenant account and recruiter `tenantId`.

## 6. Authentication requirements

### Practice signup and verification

- Accept valid learner identity data and unique normalized email.
- Hash password before persistence.
- Create an unverified account and issue a purpose-specific OTP.
- Verification accepts only the matching, unexpired OTP and marks the account verified.
- Resend invalidates/replaces prior OTP according to the chosen policy.
- Login rejects invalid credentials, inactive accounts, and unverified accounts when verification is required.

### Recruiter and tenant login

- Validate credentials against the correct account collection.
- Reject inactive, unverified, or wrong-domain accounts.
- Return a JWT and sanitized role profile.
- Never reveal whether an unrelated account exists beyond the chosen anti-enumeration policy.

### Candidate OTP login

- OTP issuance requires an active recruiter grant for the email/project context.
- Candidate login creates only the limited candidate identity.
- Candidate identity cannot enumerate or access projects without an active grant.
- Revocation blocks subsequent access and should invalidate/reject ongoing privileged operations.

### Admin login

- Authenticate against active platform-admin records.
- Return an `ADMIN` token and sanitized profile.
- Admin management APIs reject non-admin tokens.

### Token behavior

- Tokens are signed with an injected strong secret and expire according to configuration.
- Every protected HTTP route accepts Bearer authentication.
- WebSocket/SSE transports must use a browser-compatible authenticated mechanism.
- Onboarding tokens are purpose-limited.
- A future refresh/revocation feature must be explicit; it is not currently promised.

## 7. Profile requirements

- All dashboard roles can retrieve a sanitized current profile through their role-appropriate route.
- Compact edit-profile supports display-name change only.
- Name is trimmed, 2–120 characters, persisted, and returned immediately.
- Email remains read-only in the compact flow.
- No profile response contains `passwordHash`, OTP, JWT secret, encryption material, or provider credential.
- Practice/recruiter use `/api/auth/me`; tenant uses `/api/tenant-admin/me`; admin uses admin-user APIs.

## 8. Practice project requirements

### Template discovery

- Return active, available templates with sufficient metadata for list cards and detail/start decisions.
- Template detail omits hidden evaluator material until the authorized session requires server-side use.
- Decide explicitly whether discovery is authenticated or public and keep security/UI consistent.

### Session creation

- Authenticated learner/candidate can create a session only for an allowed template/project.
- The server derives owner identity from the token.
- Snapshot relevant metadata, test definitions, runtime/Dockerfile path, AI options, and estimated time.
- Repeated requests must have a defined duplicate/new-session policy.

### Session workspace

- Only the owner can list/read/update/download/submit a practice session.
- File paths are normalized and constrained to the project archive/workspace.
- File update preserves unrelated files and updates session/runtime state consistently.
- Tree output is stable, typed, and safe for the editor.
- Timer updates accept non-negative bounded seconds and cannot rewrite another user's timer.
- Submission records state and timestamp and prevents or defines later mutation.

### Download

- Produce a valid archive for the authorized session.
- Never include internal credentials, hidden evaluator secrets, host paths, or unrelated users' files.
- Bound archive generation and stream resources.

## 9. Execution requirements

- Run only inside the authorized active project/session environment.
- Support defined test types: HTTP, file existence, and command.
- Apply memory, CPU, time, process, output, and storage bounds.
- Prevent host filesystem and Docker daemon access from workload containers.
- Keep hidden tests/expected values private from candidate responses.
- Return structured per-test status and a useful aggregate result.
- Distinguish timeout, setup/compile, runtime, assertion, and infrastructure failure.
- Cancel and clean resources when client disconnects or execution fails.
- Rate-limit/concurrency-limit repeated execution.

## 10. Terminal and preview requirements

### Terminal

- Create or reuse an execution container only after authenticated project/session ownership is proven.
- Bind the WebSocket to the authenticated account and exact session.
- Stream terminal input/output with bounded frame and output sizes.
- Update last activity and expire idle containers.
- Stop/remove abandoned containers reliably.
- Command review may support recruiter workflow but cannot replace container isolation.
- A candidate cannot attach to another candidate's session by guessing an ID.

### Preview

- Proxy only an active authorized session.
- Permit only configured mapped application ports.
- Preserve appropriate HTTP method, path, query, body, and safe response headers.
- Reject unsupported protocols and dangerous hop-by-hop headers.
- Enforce timeouts and response-size controls.
- A preview URL cannot bypass normal session ownership.

## 11. AI assistance requirements

- AI message streaming is scoped to authenticated user and authorized project/session.
- Use project/candidate policy to decide provider, model, capabilities, token limit, and allowed context.
- Provider credentials remain encrypted at rest and are never returned to the client.
- Stream structured chunks/errors in a frontend-compatible format.
- Persist bounded chat history and allow authorized read/clear.
- Code indexing is project/user scoped, excludes secrets/binaries, and has retention/size limits.
- Provider calls enforce endpoint allowlist/SSRF protection, timeout, output limit, and safe retry policy.
- Tool/MCP execution is schema-validated and allowlisted.
- AI cannot silently mutate files or execute commands without a separately authorized action.
- Frontend and backend must share one message method/path/body contract.

## 12. Recruiter project requirements

### Ownership

- Recruiters can list/read/update/delete only projects they own.
- Project IDs in requests never override token-derived owner.
- Deleted/inactive projects are excluded from normal operations.

### Authoring

- Recruiter can create manually or generate draft content with a configured LLM.
- Required metadata, difficulty, language/category/tags, estimated time, status, tests, Dockerfile path, and AI options are validated.
- ZIP upload belongs to an existing owned project unless a new atomic upload-create contract is deliberately added.
- File tree/read/write/delete operations normalize paths and preserve archive integrity.
- Test cases have stable IDs/types and distinguish public/private visibility.

### Sharing and access

- Recruiter can grant access by normalized candidate email, list grants, and revoke them.
- Duplicate grants have defined idempotent/conflict behavior.
- Candidate OTP and login require active grant.
- Access state and timestamps support audit without exposing OTP.

### LLM/candidate policy

- Recruiter can choose provider/model/capabilities/max tokens and recording policy for an owned project/candidate.
- API keys/secrets are write-only and encrypted.
- Settings read returns safe configuration and credential-present flags.
- Candidate AI behavior honors the resolved policy.

## 13. Recording and proctoring requirements

- Recording upload is limited to the authenticated candidate's granted assessment or the owning recruiter review flow.
- Chunk metadata binds project, candidate, order, type, and recording session.
- Enforce media type, chunk/total size, upload duration, rate, and retention limits.
- Complete operation validates expected chunks and sets a stable final state.
- Recruiter can list candidates and recordings only for owned projects.
- View endpoints authorize every request and support safe streaming/range behavior if implemented.
- Paths use safe normalized candidate identifiers.
- Consent, disclosure, retention, and deletion policy must be product-defined before production proctoring.
- Recording failures cannot expose storage paths or another candidate's content.

## 14. Interview chat and screen signalling requirements

- Messages are scoped to an authorized project/candidate pair.
- Sender identity derives from authentication, not request body.
- Validate message length/type and rate-limit sends.
- History ordering is deterministic and bounded/paginated.
- Screen/WebRTC signalling authenticates both peers and confirms recruiter ownership/candidate grant.
- Signalling metadata cannot impersonate another email/role.
- Connections clean up on close/error/timeout.
- Origin checks and frame-size limits are mandatory.

## 15. Tenant-administration requirements

- Tenant admin sees and changes only their own sanitized profile.
- Tenant recruiter listing filters by current tenant and active state.
- Create/invite assigns `tenantId` from the authenticated tenant, never input.
- Delete/deactivate verifies the target belongs to the same tenant.
- Tenant onboarding token can set initial password/profile only for its intended tenant and expires.
- Tenant logo upload validates image type/size and exposes only the intended public resource.
- Tenant admin cannot access platform-admin APIs or another tenant's recruiters.

## 16. Platform-administration requirements

- Admin can authenticate and retrieve own sanitized identity.
- Admin-user CRUD validates unique email, hashes password, and enforces active state.
- Admin can create/list/read/update/toggle/delete public templates/projects.
- Admin can upload/read project source archives and manage tests.
- Admin can generate a project draft through AI with normal provider limits.
- Admin can list/create/delete recruiters with appropriate validation.
- Admin can create/update tenant administrators and logos through multipart requests.
- Admin operations should preserve actor/time audit fields.
- Dangerous deletes should be soft/recoverable where business retention requires it.

## 17. Storage requirements

- Current provider is service-local filesystem through `LocalStorageService`.
- Projects, skills, logos, and recordings occupy separate roots.
- All paths remain under the configured storage root after normalization.
- Reject ZIP slip, traversal, symlink escape, expansion bombs, invalid extensions, and oversized inputs.
- Use atomic writes and clean partial artifacts.
- Public resource mapping exposes logos only, not project/recording archives.
- A later S3 migration must preserve service-level interfaces and API contracts.

## 18. Redis requirements

- Store purpose-scoped OTPs with TTL and delete after success.
- Add issuance/verification rate limits and attempt tracking for production.
- Store code-index chunks with project/user scope and expiry.
- Redis failure returns a controlled availability error; it must not silently accept invalid OTP or lose authorization semantics.
- Local development connects to managed Aiven Redis/Valkey with TLS and injected credentials; database defaults to `0` and no localhost fallback is allowed.

## 19. Kafka requirements

- Topic configuration alone is not a user capability.
- If asynchronous execution, recording, email, audit, or terminal events are enabled, define versioned schemas and idempotent consumers first.
- Required operational design includes retry/backoff, dead-letter handling, consumer lag monitoring, retention, key strategy, and duplicate handling.
- Local JVM connectivity uses Aiven Kafka SASL over TLS with a verified CA and injected credentials.
- Topic replication follows the managed broker policy rather than forcing the former local single-replica setting.

## 20. Email requirements

- Send verification/candidate/onboarding mail from environment-configured SMTP.
- Do not expose SMTP failure details or credentials.
- Avoid blocking event-loop threads.
- Apply rate limits and anti-enumeration behavior.
- Message links/tokens use configured trusted frontend origin and expiry.

## 21. API contract requirements

- JSON uses camelCase.
- Ordinary endpoints return the standard success/message/data envelope.
- Validation uses meaningful 4xx statuses; unexpected failures use safe 5xx responses.
- Streaming/binary/proxy routes document their non-envelope format.
- No public response includes password hashes, OTPs, JWT/encryption secrets, raw LLM credentials, internal container identifiers, or unsafe storage paths.
- Changes are checked against `mutex-web-service` before merge.
- Route, method, body, response, role, and token transport must match actual browser capabilities.
- Mutex product branding, browser title, favicon, touch icons, and installed-app manifest are frontend-owned static concerns. The backend must not introduce a competing product-logo endpoint; `/api/public/logos/**` is only for tenant-uploaded organization logos.
- Removing verified-unused frontend starter/debug assets must not change backend routes, public logo storage, API contracts, or managed-service configuration; cross-service health/build checks remain required.

## 22. Security and privacy non-functional requirements

- Deny unauthenticated access by default.
- Enforce role and exact ownership/tenant/project scope.
- Authenticate REST, SSE, WebSocket, and preview independently.
- Restrict CORS/WebSocket origins to trusted applications.
- Require production JWT/encryption secrets without hardcoded fallback.
- Encrypt sensitive provider settings at rest.
- Prevent path traversal, SSRF, ZIP bombs, command injection, and container escape.
- Log no secrets or raw sensitive content.
- Record security-relevant state changes with safe actor/resource context.
- Apply upload, execution, OTP, AI, chat, and connection rate/resource limits.

## 23. Reliability and performance requirements

- Keep event-loop threads non-blocking.
- Isolate filesystem, ZIP, Docker SDK, SMTP, and other blocking integrations.
- Define timeouts and cancellation for external providers and containers.
- Avoid unbounded lists, message histories, replay buffers, archive expansion, and outputs.
- Scheduled cleanup is idempotent, observable, and non-overlapping.
- A failed operation leaves no orphan container, corrupt archive, partial upload, or inconsistent status.
- Provide liveness and dependency-aware readiness.
- APIs should return actionable controlled errors when MongoDB, Redis, Docker, mail, Kafka, or LLM providers are unavailable.

## 24. Local developer acceptance criteria

From a correctly configured checkout:

1. `./run.sh` works from any directory.
2. It sources and exports the trusted ignored `.env` without displaying any value and fails clearly when required Atlas/Aiven configuration is missing.
3. It starts no Redis, Kafka, or ZooKeeper container and rejects local/container endpoints for those services.
4. It runs Spring Boot locally on `localhost:8080`.
5. It connects to Aiven Redis/Valkey through TLS and Aiven Kafka through SASL/TLS using a verified CA.
6. `GET /health` responds.
7. Ctrl+C stops only the backend JVM; managed services remain external.
8. A stale port-8080 listener produces a clear Spring failure and is resolved by stopping the correct stale process, not by changing product configuration.
9. `cd main && ./mvnw -q -DskipTests compile` succeeds.
10. The test suite becomes a required gate after the documented JDK/Mongo test-environment issues are repaired.
11. `.env` remains local, Git-ignored, and Docker-excluded; it is the only local runtime configuration source and may contain the Kafka CA only as `KAFKA_CA_CERT_BASE64`. `.env.example` contains placeholders only, and no credential, encoded CA, or generated certificate appears in the tracked diff or build context.

## 25. Current limitations that must remain visible

- WebSocket authentication/ownership is incomplete.
- Preview ownership authorization is incomplete.
- WebSocket origins are too broad.
- Secret defaults are unsafe for deployment.
- Several frontend service routes/methods drift from backend.
- Native EventSource authentication does not match the protected SSE route.
- Kafka business pipelines are not implemented despite topic configuration.
- Some reactive flows contain blocking/manual subscription patterns.
- AI MCP/context flows are partial.
- Public-template naming and security do not align.
- Full tests are environment-sensitive and currently not a reliable green gate.
- Production-grade sandboxing, recording policy, rate limits, and retention require more work.

## 26. Out of scope unless separately requested

- Native mobile clients.
- Billing/subscription enforcement.
- Full enterprise SSO/SCIM.
- Production Kubernetes deployment.
- A guaranteed S3 migration.
- Refresh-token/revocation platform.
- General social/community/contest backend.
- Automated plagiarism detection.
- Claims of production-ready proctoring or execution isolation before the security gates pass.

## 27. Definition of done for backend product work

A feature is done only when:

- required user behavior is implemented end-to-end;
- request validation and safe response DTOs exist;
- authentication, role, ownership, and tenant/project scope are tested;
- blocking/external work is bounded and cancellable;
- errors are consistent and do not leak internals;
- frontend consumer and backend contract match;
- tests/compile/build checks pass or any environment blocker is precisely reported;
- security/privacy implications are addressed;
- relevant anchors in both repositories are updated;
- no unrelated working-tree changes are included.

## Last audited

2026-07-19
