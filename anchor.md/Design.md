# Backend Design and Engineering Standards

This document is the backend implementation specification. Apply it to every new endpoint, service, persistence change, integration, and refactor. Existing deviations are recorded explicitly so future work does not accidentally copy them as preferred design.

## 1. Design principles

1. Security and ownership are enforced by the server, never inferred from UI visibility.
2. WebFlux event-loop threads must remain non-blocking.
3. Controllers handle transport; services handle business logic; repositories handle persistence.
4. Public DTOs are deliberately shaped and sanitized; persistence models are not API contracts.
5. Every cross-role query is tenant/user/project scoped.
6. Configuration and secrets come from the environment, not source.
7. REST, SSE, WebSocket, preview, and Docker lifecycles receive equal security review.
8. Changes remain compatible with `mutex-web-service` or update both sides atomically.
9. Failures are explicit, observable, and recover resources.
10. Documentation states delivered behavior and known gaps separately.

## 2. Module boundary standard

Use this dependency direction:

```text
Controller / WebSocket handler
          |
          v
     application service
          |
          +--> repository
          +--> integration adapter
          +--> shared utility
```

- Controllers parse path/query/header/body/multipart data, apply `@Valid`, obtain authenticated identity, and select HTTP status/stream type.
- Services perform use-case orchestration, resource ownership checks, state transitions, and integration calls.
- Repositories expose intention-revealing reactive queries such as owner- and active-scoped lookups.
- Models describe stored records. Keep transport-only fields out of them.
- DTOs define stable request and response schemas.
- Configuration classes wire clients, serializers, security matchers, WebSocket mappings, and topic beans.
- Utilities must not become untyped business-service dumping grounds.

Do not call repositories directly from unrelated controllers, embed role policy only in a frontend, or let a controller assemble an entire business workflow.

## 3. Package and naming conventions

- Package by domain under `com.mutex`: `auth`, `project`, `recruiter`, `tenant`, `admin`, `terminal`, `execution`, `ai`, `interview`.
- Types: `PascalCase`; methods/fields: `camelCase`; constants: `UPPER_SNAKE_CASE`.
- Request types end in `Request`; response types end in `Response`; persisted objects use domain names.
- Controller paths use lowercase kebab-case for multiword URL segments.
- Mongo collection names use lowercase snake_case.
- Reactive return variables should describe data, not mechanics; avoid names such as `mono1`.
- Preserve existing `projectId`, `sessionId`, and `userEmail` terminology across paired APIs.
- Legacy `projectS3Key` names refer to local archive keys today; do not introduce more S3-specific names until storage is actually migrated.

## 4. REST resource design

Preferred base shape:

```text
/api/{role-or-domain}/{resource}
/api/{role-or-domain}/{resource}/{resourceId}
```

- `GET` reads and must not mutate state.
- `POST` creates resources or executes non-idempotent actions.
- `PUT` updates an identified resource or idempotent setting.
- `PATCH` changes one explicit aspect, such as activation state.
- `DELETE` deactivates or removes according to the domain's documented retention rule.
- Use nouns for resources and clear action suffixes only when the operation is not CRUD: `/submit`, `/run`, `/generate`, `/complete`, `/revoke`.
- Do not create two spellings for the same operation solely for one frontend screen.
- New pagination/list filters belong in query parameters with documented defaults and bounds.
- File-content paths must be normalized and passed as query/body values, not concatenated unchecked into filesystem paths.

## 5. Response envelope and status codes

Ordinary JSON APIs should use:

```json
{
  "success": true,
  "message": "Human-readable result",
  "data": {}
}
```

Errors should use the same conceptual shape:

```json
{
  "success": false,
  "message": "Safe actionable description",
  "data": null
}
```

Exceptions are streaming bodies, binary downloads, multipart/file responses, WebSocket frames, and preview proxy responses.

Status guidance:

| Situation | Status |
|---|---|
| Successful read/update/action | `200 OK` |
| Resource created | `201 Created` where practical |
| Successful empty deletion | `204 No Content` or established wrapped `200`, consistently per API |
| Invalid syntax/validation | `400 Bad Request` |
| Missing/invalid authentication | `401 Unauthorized` |
| Authenticated but insufficient role/ownership | `403 Forbidden` |
| Resource absent or inactive | `404 Not Found` |
| Duplicate/conflicting state | `409 Conflict` |
| Payload too large | `413 Payload Too Large` |
| Unsupported media/type | `415 Unsupported Media Type` |
| Rate limit | `429 Too Many Requests` |
| Unexpected server failure | `500 Internal Server Error` without internal stack details |
| Unavailable provider/dependency | `502` or `503`, chosen by failure meaning |

Do not return `200` with `success: false` for a real HTTP error in new code.

## 6. Request validation

- Apply `@Valid` to validated bodies and multipart DTOs.
- Use `@NotBlank`, `@NotNull`, `@Email`, `@Size`, numeric bounds, and enum validation close to the transport boundary.
- Trim names and other human text before persistence.
- Display name is 2–120 characters in the compact profile flow.
- Normalize email to the established canonical case before uniqueness or ownership checks.
- Validate provider, model, capability, role, status, test type, port, archive type, MIME type, and filename against allowlists.
- Reject unknown or dangerous file paths after canonical normalization.
- Bound ZIP entry count, expanded byte size, per-file size, request size, recording size, chat length, history size, token count, and command duration.
- Never trust client-supplied `ownerId`, `tenantId`, `userId`, `role`, verification state, active state, storage key, or container ID.

## 7. Authentication and JWT design

- The only current REST token transport is `Authorization: Bearer <JWT>`.
- Validate signature, expiry, structure, and expected claims before creating an authenticated principal.
- Derive authorities from verified claims and prefix them consistently with `ROLE_` for Spring authorization.
- Passwords use a strong one-way encoder; plaintext passwords never enter logs, MongoDB, responses, or anchors.
- JWT secret and expiration are injected configuration. Production startup must fail if a secure secret is absent.
- Avoid free-form role strings. Consolidate `PRACTICE`, `RECRUITER`, `TENANT_ADMIN`, `ADMIN`, `CANDIDATE`, and `ONBOARDING` into a single authoritative representation.
- Onboarding tokens are purpose-limited and must not authorize tenant business APIs.
- Candidate tokens are scoped to the granted assessment identity and should carry/resolve project access rather than serving as general learner tokens.
- Refresh/revocation policy is not currently implemented; do not imply it exists.

## 8. Authorization and ownership design

Role checks answer “may this kind of user use this domain?” Ownership checks answer “may this user access this exact record?” Every protected resource needs both where applicable.

Examples:

- Practice session: `session.userId == authenticated account id` and active.
- Recruiter project: `project.ownerId == authenticated recruiter id` and active.
- Tenant recruiter: `recruiter.tenantId == authenticated tenant id` and active.
- Candidate assessment: active `ProjectAccess` for token email and project, verified/not revoked.
- Recording: authenticated recruiter owns the project, or the candidate is uploading only to their own granted project identity.
- Terminal: authenticated user owns the project/session or has an explicitly authorized recruiter monitoring relation.
- Preview: authenticated user owns/has access to the session and requested port is allowed.
- Interview chat: sender identity and requested project/candidate pair are derived/verified server-side.
- Admin mutations: `ADMIN` plus target validation; prevent accidental deletion of the last necessary admin where policy requires.

Prefer repository queries that include ownership and `active = 1`; do not load a record by ID and forget the second check.

## 9. Security matcher design

- Place exact exceptions before wildcard matchers. `/api/auth/me` must stay before `/api/auth/**`.
- Public routes must be enumerated and justified; “the frontend needs it” is not sufficient.
- `OPTIONS` may be public for preflight.
- Admin, tenant, recruiter, practice/candidate matchers remain domain-separated.
- Recording exceptions must remain narrower than `/api/recruiter/**` and still enforce identity in service code.
- `anyExchange().authenticated()` is the safe fallback.
- Method-level authorization supplements, but does not replace, route and ownership checks.
- Any new controller must be evaluated against matcher ordering before merge.

## 10. CORS and origin policy

- REST credentials are allowed only for configured trusted origins.
- Current intended development origins include `http://localhost:3000` and `http://localhost:5173`; deployed Mutex origins use the configured `https://*.mutex.dev` pattern.
- Never combine credentialed requests with an unrestricted `*` origin.
- WebSocket origin policy must match the REST trust model; the current wildcard WebSocket configuration is debt.
- Explicitly document allowed methods and headers, including `Authorization` and content types.
- Add deployed origins through environment/configuration rather than source edits where possible.

## 11. WebSocket design

Before accepting terminal or screen sockets:

1. Authenticate during handshake using a transport the server actually validates.
2. Do not rely on an unparsed `?token=` query parameter.
3. Derive email, role, and account ID from verified identity, not URL values.
4. Resolve the project/session and enforce ownership/access.
5. Bind the socket to one authorized purpose.
6. Validate message type and size.
7. Limit connections and signalling frequency.
8. Remove session/relay state on close, cancellation, timeout, and error.
9. Restrict origins.
10. Log identifiers and outcomes without frame content, code, credentials, or tokens.

Terminal frames may be raw text/binary according to the xterm bridge. Screen/WebRTC signalling uses structured JSON with a versioned message type, but identity fields cannot override the authenticated binding.

## 12. SSE design

- Declare `text/event-stream` explicitly.
- Authenticate before stream creation and enforce resource ownership.
- Browsers' native `EventSource` cannot set arbitrary Authorization headers. Choose an intentional solution: authenticated same-site cookie, short-lived one-purpose stream ticket, or fetch-based stream client.
- Never put a long-lived general JWT in query logs.
- Send heartbeats when infrastructure requires them.
- Release sinks/subscriptions on cancellation.
- Bound replay/buffer behavior for slow clients.
- Define event names and payload schemas; do not make the UI parse log strings.
- AI chat uses `POST` streaming, while terminal notifications use `GET`; keep frontend clients aligned with those actual methods.

## 13. Reactive programming rules

- Controller and service APIs use `Mono<T>` or `Flux<T>` through the full request chain.
- Compose with `map`, `flatMap`, `switchIfEmpty`, `zip`, `then`, `onErrorMap`, and `defer`; do not manually subscribe inside request code.
- Never call `.block()`, `blockFirst()`, `blockLast()`, `Thread.sleep`, or blocking latch waits on a Netty event-loop thread.
- Wrap unavoidable filesystem, ZIP, Docker SDK, process, mail, and legacy client calls with `Mono.fromCallable`/`fromRunnable` and `subscribeOn(Schedulers.boundedElastic())`.
- Bound concurrency for archive entries, model calls, Docker operations, and recording chunks.
- Propagate cancellation and timeouts to downstream work.
- Do not hide exceptions with empty fallback data unless the API explicitly defines that behavior.
- Scheduled jobs may subscribe at the application boundary, but must include error handling, avoid overlap, and make cleanup idempotent.
- Existing `.block()`, manual `.subscribe()`, and latch usage in Docker/storage flows is debt to remove progressively.

## 14. Persistence design

- Use reactive repositories only on request paths.
- All user-facing records use stable IDs and appropriate timestamps.
- Update `updatedAt` on successful mutation.
- Prefer soft deletion through `active = 0` where current domains depend on audit/history.
- Every ordinary query excludes inactive records unless explicitly performing an administrative audit.
- Enforce unique email constraints for each account domain and handle duplicate-key races as `409`.
- Add indexes for recurring owner/project/email/status/time queries.
- Store time consistently; new work should prefer UTC-aware types and translate for display at the frontend.
- Avoid unbounded embedded arrays for chat history, recording chunks, test results, or audit events.
- Schema changes require backwards-compatible reads or a migration plan.
- Persist enum-like states from a controlled set; avoid arbitrary strings.

## 15. DTO and data-exposure design

- Responses must omit `passwordHash`, OTP, raw/encrypted API credentials, encryption IV/material, internal container IDs, unrestricted filesystem paths, and sensitive storage keys.
- LLM settings reads return provider/model/capability configuration and only a safe “credential configured” indication.
- User responses return the fields needed by the role UI, not raw Mongo documents.
- Use immutable/record-style DTOs where compatible with the codebase.
- Map persistence models to DTOs in a clear mapper/service location.
- Keep internal error messages and provider response bodies out of user-facing responses.
- For profile editing, accept only `{ "name": string }`; do not combine email/password changes with the lightweight modal contract.

## 16. Profile contract

| Role | Read/update route | Rules |
|---|---|---|
| Practice | `GET/PUT /api/auth/me` | sanitized profile; display name only on PUT |
| Recruiter | `GET/PUT /api/auth/me` | sanitized profile; display name only on PUT |
| Candidate | `GET /api/auth/me` | assessment identity; update support is not promised |
| Tenant admin | `GET/PUT /api/tenant-admin/me` | tenant-scoped response, no password hash |
| Platform admin | admin-user APIs | existing admin management contract |

Names are trimmed and validated at 2–120 characters. Email is read-only in this flow. Return the updated sanitized object so the frontend can update Zustand/local display immediately.

## 17. File, archive, and local-storage design

- Root all paths beneath the configured storage directory.
- Normalize and verify the resolved path remains beneath that root.
- Convert email/path fragments to safe identifiers without collisions where possible.
- Permit known archive/media/logo extensions and validate actual content/MIME where feasible.
- Reject absolute paths, `..`, symlinks escaping root, ZIP-slip entries, device names, and control characters.
- Set compressed/uncompressed size, entry-count, depth, and time limits.
- Write atomically through a temporary file then move/replace.
- Clean partial files when an upload fails.
- File replacement must preserve unrelated ZIP entries and surface errors.
- Public logo access must not expose the general storage tree.
- Recording view routes must authorize the project/candidate relation before serving bytes.
- Storage model names and configuration should be provider-neutral until S3 is actually introduced.

Current layout:

```text
storage/projects/{projectId}.zip
storage/skills/{id}.zip
storage/logos/{id}{extension}
storage/recordings/{projectId}/{safeEmail}/{chunk}.webm
```

## 18. Docker execution design

- Never trust a client-selected image, Dockerfile, container ID, host port, volume path, command, or resource limit.
- Use server-side allowlists/templates.
- Current containers use `/workspace`, TTY/stdin, bridge networking, random host mappings for 3000/5173/8080/4200, memory limit, CPU quota, and delayed cleanup.
- A production-grade sandbox should use no network by default, non-root user, read-only root filesystem where possible, dropped capabilities, seccomp/AppArmor, PID/process limits, memory swap controls, disk quotas, execution timeouts, and no Docker socket inside workloads.
- Always scope terminal sessions to authenticated owners.
- Container creation failure must remove partial state.
- Stop/remove must be idempotent and tolerate already-absent containers.
- Update activity on meaningful input/output and expire idle sessions.
- Redact commands if they may contain secrets; never log environment contents.
- The current first-command-token allowlist and manual approval are workflow aids, not a security sandbox.
- Preview ports must come from the server allowlist and active mapped bindings.

## 19. Test execution design

- Supported test concepts include HTTP checks, file existence, and commands.
- Separate public results (candidate-visible diagnostics) from private results (hidden evaluator data).
- Enforce total suite timeout and per-test timeout.
- Bound output bytes and sanitize ANSI/control content returned through JSON.
- Do not include private expected values or hidden commands in candidate responses.
- Tests execute only in the authorized project session container.
- Repeated “run” calls need rate/concurrency limits.
- Failures should distinguish compile/setup, timeout, runtime, assertion, and infrastructure errors.

## 20. AI and secret design

- `LlmApi` is the provider boundary; provider-specific parsing belongs in adapters.
- Validate endpoint scheme/host to prevent SSRF when custom endpoints are allowed.
- Encrypt provider credentials at rest with a required environment key and authenticated encryption.
- Never return decrypted credentials or log request headers/provider payloads containing them.
- Define model timeouts, token/output caps, retry limits, and cancellation.
- Do not retry non-idempotent provider actions blindly.
- Treat project files, prompts, model output, and MCP tool output as untrusted data.
- Retrieval/index keys must include user/project scope and expiry.
- Tool calls require explicit schemas, allowlists, authorization, and output validation.
- Persist chat history with bounded size/retention.
- Disclose incomplete MCP/context paths as incomplete; do not fabricate tool results.

## 21. OTP and email design

- Generate OTPs using a cryptographically secure source.
- Default shape is six digits with a ten-minute expiry; configuration may override only within safe bounds.
- Redis key includes purpose and normalized email so different flows cannot reuse codes.
- Delete on successful verification.
- Rate-limit issuance and verification attempts; add attempt counters/lockout before production.
- Responses should avoid account enumeration.
- Email sending is blocking and belongs on bounded elastic or an async event worker.
- Never log the OTP in production.

## 22. Kafka design

- Topic definitions are not proof of an event-driven feature.
- Current configured topics: `terminal.output`, `code.execution`, `execution.result`, `recording.chunk`, `otp.email`.
- Before publishing business events, define versioned schemas, keys/partitioning, consumer groups, retries, idempotency, dead-letter handling, retention, and observability.
- Do not run both an inline side effect and an event consumer side effect without an idempotency strategy.
- Managed Kafka uses `SASL_SSL`; `SCRAM-SHA-256` is the default mechanism unless the Aiven service is deliberately configured otherwise.
- Trust the Aiven project CA through the launcher-generated temporary PEM truststore decoded from ignored `KAFKA_CA_CERT_BASE64`. Never disable hostname/certificate verification or commit either encoded or decoded CA/credential material.
- Topic declarations specify application partition needs but defer replication factor to Aiven's broker/service policy.

## 23. Error handling and logging

- Convert domain failures to `ApiException` or a typed equivalent handled centrally.
- Include a stable safe message and suitable status.
- Log once at the boundary with request/correlation ID and resource identifiers.
- Never log JWTs, passwords, OTPs, provider keys, encryption material, full candidate code, full recordings, or `.env` content.
- Provider/Docker/Mongo errors may be logged with sanitized class/message and correlation context.
- Do not expose stack traces, Mongo query internals, host filesystem paths, or provider credentials to clients.
- Avoid `catch (Exception) { return empty; }`; distinguish absence from infrastructure failure.

## 24. Observability and operational behavior

- `/health` is the minimal liveness surface; add dependency-aware readiness separately when needed.
- Record latency/error counts by endpoint and provider without high-cardinality secrets.
- Track active terminal containers, cleanup failures, execution duration, AI latency/token usage, OTP rate, recording upload failures, and storage size.
- Scheduled cleanup must report failures and skipped/overlapping runs.
- Startup logs may state which services/origins are configured, never their credentials.
- Application shutdown should cancel streams and clean controllable resources; managed Redis/Valkey and Kafka lifecycles are external to this process.

## 25. Configuration design

- `.env` is a trusted local shell-compatible file, ignored and untracked; URI or values containing shell metacharacters must be quoted.
- `.env.example` is the tracked placeholder-only contract. Never place a working provider URI, password, token, access key, or encryption key in it.
- `application.properties` maps environment variable names. Managed Redis/Kafka endpoints and credentials have no localhost or plaintext fallback.
- Secret configuration has no usable production fallback.
- `run.sh` exports assignments from the single ignored `.env` with `set -a`, validates only required names and safe protocol expectations, and never prints secret values.
- `.env` owns all local runtime configuration, including Aiven endpoints, users, passwords, TLS/SASL settings, and the Kafka project CA encoded as `KAFKA_CA_CERT_BASE64`; there is no secondary override directory.
- The launcher materializes that encoded CA into a mode-`600` temporary PEM, exports only the temporary path to Spring/Kafka, unsets the encoded environment value before Maven starts, and removes the PEM through an exit trap. `.env` remains excluded by both Git and Docker so neither credentials nor CA material enter commits, build contexts, or image layers.
- Spring Boot Compose integration and repository Redis/Kafka/ZooKeeper Compose definitions are intentionally absent.
- Backend port remains `8080` unless both repositories and deployment configs are intentionally migrated.
- Local/container-only Redis or Kafka endpoints must be rejected by the launcher.
- Validate required values at startup with clear names, not values.
- Git ignore files must be UTF-8 and `git check-ignore .env` must pass. Untracking a secret file does not purge Git history; rotate exposed credentials and coordinate any history rewrite separately.

## 26. Testing standard

For each use case, cover:

- happy path;
- validation failure;
- unauthenticated request;
- wrong role;
- right role but wrong owner/tenant/project;
- inactive/missing resource;
- duplicate/conflict;
- downstream timeout/failure;
- sensitive-field omission;
- cancellation/cleanup for streams and containers.

Use WebFlux test tools and Reactor `StepVerifier`. Mock external providers at their adapters. Docker integration tests must be explicitly categorized and clean up resources. Fix the current Mockito/JDK agent compatibility and isolate context tests from a real Mongo URI so `./mvnw test` becomes a reliable gate.

## 27. Cross-service compatibility checklist

Before changing a route, method, body, response, role, stream format, or status:

1. Search `mutex-web-service/src` for all consumers.
2. Confirm base URL and token transport.
3. Confirm request field names and multipart names.
4. Confirm response-envelope unwrapping.
5. Confirm SSE/WebSocket browser constraints.
6. Update both repositories if compatibility changes.
7. Update all affected anchors.
8. Run backend compile/tests and frontend type/build checks.

Browser identity is outside the backend API contract: the sibling frontend owns the canonical Mutex logo, document title, favicon/ICO/touch icons, and web manifest. Backend public-logo routes are exclusively for tenant organization assets. Do not add a backend favicon/static-brand endpoint or change CORS/security/storage to work around browser icon caching.

Frontend-only static cleanup requires no backend source change when a repository-wide reference audit proves the files are unused and the frontend production build plus backend health remain green. Never move backend credentials or managed-service CA material into frontend assets as part of such cleanup.

Known drift is listed in `Architecture.md` and `Memory.md`; do not add new drift.

## 28. Definition of a correctly designed backend change

A change is ready only when it is validated, authenticated, role-checked, owner-scoped, reactive-safe, resource-bounded, sanitized, consistently error-mapped, observable without leaking secrets, compatible with the frontend, tested in proportion to risk, and documented. For WebSocket, preview, Docker, recording, AI, and file changes, include an explicit abuse/failure review.

## Last audited

2026-07-19
