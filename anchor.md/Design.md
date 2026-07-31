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
- `projectArchiveKey` contains the Cloudflare R2 object key for a project archive; `skillArchiveKey` does the same for an LLM skill archive. Do not reintroduce provider-mismatched S3 field names.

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
- Growing collection endpoints must use `PageSpec`, `ReactivePageService`, and
  `PageResponse`; do not load a full Mongo collection and slice it in a
  controller. Allowlist sort fields, escape search text, use zero-based pages,
  cap page size at 100, and add `_id` as the deterministic sort tiebreaker.
- In-memory pagination is allowed only for already bounded operational state
  such as pending terminal approvals. Cursor event feeds must publish an
  explicit maximum. Full archive traversal is reserved for background work
  that necessarily processes every file and must enforce a hard file-count
  ceiling.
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
- After claim validation, account JWT subjects must still resolve to an active
  record in the role-specific repository. Soft-deleting an admin, tenant
  admin, or recruiter invalidates further REST use of an already-issued JWT
  without pretending that a general token denylist exists.
- Tenant-admin and recruiter validation must additionally require the
  persisted account role and verified email, resolve its persisted `tenantId`,
  and require the shared `tenant_settings.is_tenant_active`. Whole-tenant
  deactivation therefore invalidates every account JWT in that organization.
- Passwords use a strong one-way encoder; plaintext passwords never enter logs, MongoDB, responses, or anchors.
- JWT secret and expiration are injected configuration. Production startup must fail if a secure secret is absent.
- Account-token lifetime is configured separately from limited-purpose tokens: recruiter/tenant/admin default to 30 days; candidate/onboarding default to 24 hours. Never lengthen candidate authorization beyond its independently enforced invitation/session deadline.
- Avoid free-form role strings. The product role set is `ADMIN`, `TENANT_ADMIN`, `RECRUITER`, and invite-only `CANDIDATE`; `ONBOARDING` is a purpose-limited token authority.
- Onboarding tokens are purpose-limited and must not authorize tenant business APIs.
- Candidate tokens are scoped to one granted assessment identity; they are
  never general-user tokens. The token subject must equal its email claim, and
  its tenant/project/access claims must resolve the exact active,
  OTP-verified, started `ProjectAccess`.
- Every candidate session create/read/mutation separately binds the requested
  session to that same access ID, project, email, and invitation `startedAt`,
  then enforces session status and the fixed deadline. Unverified current-
  invitation access returns `CANDIDATE_VERIFICATION_REQUIRED`; never treat a
  token or session from another invitation as verification.
- Refresh/revocation policy is not currently implemented; do not imply it exists.
- Browser logout clears client state but does not server-denylist an already issued JWT. Do not claim cryptographic/server revocation until a real denylist or refresh-token system exists.

## 8. Authorization and ownership design

Role checks answer “may this kind of user use this domain?” Ownership checks answer “may this user access this exact record?” Every protected resource needs both where applicable.

Examples:

- Recruiter project: `project.ownerId == authenticated recruiter id` and active.
- Tenant recruiter: `recruiter.tenantId == authenticated tenant id` and active.
- Recruiter account creation/list/removal: `TENANT_ADMIN` only. Platform
  `ADMIN` cannot use the tenant recruiter domain; the server derives both
  `tenantId` and creator identity from the active tenant principal.
- Candidate assessment: `session.userId` equals the token email, active OTP-verified `ProjectAccess` exists for that email/project, the session belongs to the current invitation start, and its fixed deadline has not passed.
- Recording: authenticated recruiter owns the project, or the candidate is uploading only to their own granted project identity.
- Terminal: authenticated user owns the project/session or has an explicitly authorized recruiter monitoring relation.
- Preview: authenticated user owns/has access to the session and requested port is allowed.
- Preview forwarding strips platform authorization/cookie/proxy credentials
  and hop-by-hop headers before contacting candidate-controlled code.
- Interview chat: sender identity and requested project/candidate pair are derived/verified server-side.
- Admin mutations: `ADMIN` plus target validation; prevent accidental deletion of the last necessary admin where policy requires.

Prefer repository queries that include ownership and `active = 1`; do not load a record by ID and forget the second check.

### Candidate invitation lifecycle

- Normalize candidate email with trimmed locale-independent lowercase before grant lookup, persistence, OTP keys, revoke, and candidate token identity.
- Treat recruiter-pasted project dotenv content as write-only secret input. Validate and normalize before encryption, never log or return values/ciphertext/revisions, never place them in source archives/image layers/candidate session responses, and bind each runtime environment snapshot to the immutable READY image mapping produced by final save.
- Generate a fresh 32-byte cryptographically random invitation token for each new or retried delivery. Email the unpadded base64url token, persist only its SHA-256 hash, exclude the hash from response/diagnostic serialization, and resolve the candidate/project from the hash at Start-test and OTP-verification time. Never accept candidate email/project in those public requests.
- Persist a new active access row as `PENDING`, record the delivery attempt, send mail on bounded elastic, and set `INVITED` plus `invitationSentAt` only after the mail sender completes successfully.
- If delivery throws, persist `DELIVERY_FAILED` and return a safe `502` dependency error. The recruiter may retry that exact active record; retry must not create another grant.
- Existing active secure Invited/Joined records are idempotent. Never resend them, clear OTP verification, or reset `startedAt`. An unjoined pre-token row is the explicit `LINK_UPDATE_REQUIRED` exception; a revoked candidate receives a new invitation-scoped access row when invited again.
- A concurrent `PENDING` record is not resent immediately; a stale pending attempt may be retried after the bounded recovery window.
- Return a sanitized `ProjectAccessResponse` with product states `SENDING`, `INVITED`, `JOINED`, `COMPLETED`, `EXPIRED`, `DELIVERY_FAILED`, `LINK_UPDATE_REQUIRED`, or `REVOKED`. Enrich it with terminal `completedAt` and the latest ordinary-submission timestamp, passed/total tests, and elapsed seconds for the same project/candidate. Repeated Submit replaces only those `lastSubmission*` metrics and keeps the session active. `COMPLETED` means explicit Finish Test or timeout completion, while `EXPIRED` means the fixed deadline elapsed without browser completion. Do not make the frontend reconstruct status, completion, or result metrics from persistence records.
- Treat legacy duplicate active access rows as compatibility data, not a request failure: singular reads select newest by `grantedAt`/`_id`, lists deduplicate normalized email, and revoke deactivates every match. Apply newest-by-time ordering to singular active-recording reads as well.
- Before candidate OTP creation/email, load the active invitation and project and reject an already-started invitation at or beyond `startedAt + estimatedMinutes` with `410 Gone`. Repeat this check before OTP verification so expiry never needlessly creates, sends, or consumes a code.
- Invalid shape, unknown hash, revoked access, inactive project, invalid duration, and elapsed deadline all produce the same terminal `410 Gone` invitation response. Do not reveal whether a raw token exists or which email/project it maps to.
- Keep candidate identity authentication separate from invitation verification. `ProjectSessionService` returns stable code `CANDIDATE_VERIFICATION_REQUIRED` when an active grant lacks OTP verification or `startedAt`; missing/revoked access uses a different authorization response. This distinction is product state, not merely log wording.

## 9. Security matcher design

- Place exact public method/path exceptions before role wildcards. Login,
  candidate invitation preflight/OTP/verify, admin login, and tenant onboarding
  are individually enumerated; `/api/auth/**` is not a public wildcard.
- Public routes must be enumerated and justified; “the frontend needs it” is not sufficient.
- `OPTIONS` may be public for preflight.
- Admin, tenant, recruiter, and candidate matchers remain domain-separated.
- Recording exceptions must remain narrower than `/api/recruiter/**` and still enforce identity in service code.
- `anyExchange().denyAll()` is the safe fallback. Unclassified controller paths
  must remain unreachable until a reviewed role policy is added.
- Method-level authorization supplements, but does not replace, route and ownership checks.
- Any new controller must be evaluated against matcher ordering before merge.

## 10. CORS and origin policy

- REST credentials are allowed only for configured trusted origins.
- Current intended development origins include `http://localhost:3000` and `http://localhost:5173`; deployed Mutex origins use the configured `https://*.mutex.dev` pattern.
- Never combine credentialed requests with an unrestricted `*` origin.
- WebSocket origin policy uses the same explicit trusted-origin patterns as
  REST. Add deployed origins through reviewed configuration rather than a
  wildcard.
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
- Frame AI output explicitly as named server-sent events with a JSON `ChatStreamChunk` payload. Do not stream raw token strings because leading spaces are meaningful model output and SSE's optional post-colon separator can consume them. Provider adapters must accept both raw `data:` frames and WebClient-decoded event data, and an all-empty/malformed provider stream must become a controlled dependency error rather than HTTP 200 with no answer.
- Log chat lifecycle using session/option identifiers only; never log candidate prompts, generated text, JWTs, or provider credentials.

## 13. Reactive programming rules

- Controller and service APIs use `Mono<T>` or `Flux<T>` through the full request chain.
- Compose with `map`, `flatMap`, `switchIfEmpty`, `zip`, `then`, `onErrorMap`, and `defer`; do not manually subscribe inside request code.
- Never call `.block()`, `blockFirst()`, `blockLast()`, `Thread.sleep`, or blocking latch waits on a Netty event-loop thread.
- Wrap unavoidable filesystem, ZIP, Docker SDK, process, mail, and legacy client calls with `Mono.fromCallable`/`fromRunnable` and `subscribeOn(Schedulers.boundedElastic())`.
- Bound concurrency for archive entries, model calls, Docker operations, and recording-segment ingestion.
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
- Prefer Spring Data derived query methods when the method name fully expresses the lookup. If an explicit `@Query` is necessary, every numbered placeholder must have a corresponding bindable method parameter and focused execution coverage; application-context startup alone does not execute deferred reactive queries.
- Store time consistently; new work should prefer UTC-aware types and translate for display at the frontend.
- Avoid unbounded embedded arrays for chat history, recording parts, test results, or audit events. Recording metadata points to one complete storage object.
- Schema changes require backwards-compatible reads or a migration plan.
- Persist enum-like states from a controlled set; avoid arbitrary strings.

## 15. DTO and data-exposure design

- Responses must omit `passwordHash`, OTP, encrypted API credentials,
  encryption IV/material, internal container IDs, unrestricted filesystem
  paths, and sensitive storage keys. Raw project LLM keys are also omitted
  except by the dedicated owner-authorized recruiter credential response.
- General LLM settings reads return provider/model/capability configuration and
  only a safe “credential configured” indication.
- Recruiter-owned project LLM reads expose `credentialConfigured` and
  `toolConnectionConfigured` booleans. When Edit explicitly requests one
  option's key, the service verifies the authenticated recruiter owns the
  project before decrypting it; ciphertext is never serialized. Updates
  preserve existing values only by matching the same stable option ID.
- User responses return the fields needed by the role UI, not raw Mongo documents.
- Use immutable/record-style DTOs where compatible with the codebase.
- Map persistence models to DTOs in a clear mapper/service location.
- Keep internal error messages and provider response bodies out of user-facing responses.
- For profile editing, accept only `{ "name": string }`; do not combine email/password changes with the lightweight modal contract.

## 16. Profile contract

| Role | Read/update route | Rules |
|---|---|---|
| Recruiter | `GET/PUT /api/auth/me` | sanitized profile; display name only on PUT; tenant-authoritative branding in response |
| Candidate | `GET /api/auth/me` | assessment identity; update support is not promised |
| Tenant admin | `GET/PUT /api/tenant-admin/me` | tenant-scoped response, no password hash; display-name update only |
| Platform admin | admin-user APIs | existing admin management contract |

Names are trimmed and validated at 2–120 characters. Email is read-only in this flow. Return the updated sanitized object so the frontend can update Zustand/local display immediately.

Platform-admin tenant create/update is a multipart organization contract at
`GET/POST /api/admin/tenants` and `PUT /api/admin/tenants/{tenantId}`.
Company name and an allowlisted `themeColor` are always required. Creation
requires a supported image logo. Update may omit the
file only when `companyLogoKey` already identifies the tenant's stored logo;
the API must never require a browser to repopulate an unchanged file input.
Legacy missing themes resolve to `TenantSettings.DEFAULT_THEME_COLOR` in the
client until the record is next saved.

Tenant-admin account creation is a separate multipart contract. It accepts
only individual name/email/phone plus an existing `tenantId`. Platform-admin
account edit accepts the same fields and may reassign the administrator to
another existing tenant. Reassignment updates both tenants' administrator
counts and lifecycle state without changing either tenant's branding.

Recruiter organization branding is a read-only contract at
`GET /api/recruiter/branding`. It returns the shared tenant identity needed to
render recruiter workspaces but exposes no recruiter write route. The unique
`tenant_settings` record is authoritative. Its Mongo `_id` is the tenant ID;
do not persist a second tenant-ID field or copy branding into tenant-admin or
recruiter rows.

Candidate invitation presentation uses the same tenant source of truth.
Invitation preflight returns company name, public logo key, and allowlisted
theme even when project setup is still incomplete. Successful OTP verification
returns those fields plus tenant ID so the authenticated candidate workspace
keeps the same presentation after refresh. Candidate input never selects the
tenant or supplies branding.

Tenant-admin Organization settings use multipart
`PUT /api/tenant-admin/branding` with the same company-name/theme/logo policy.
The authenticated tenant-admin subject selects its `TenantUser`, whose
`tenantId` references the shared settings document `_id`; the client never
sends a tenant ID. Personal name edits remain a separate
`PUT /api/tenant-admin/me` operation.
Recruiter invitation is a separate JSON contract containing
only normalized name/email. It stores no initial password, emails a limited
`ONBOARDING` token, and the shared public onboarding endpoint hashes the
recruiter-chosen password before marking the recruiter verified.

New tenant settings start with `number_of_admins=0` and
`is_tenant_active=false`. Assigning administrators recomputes the count.
Password onboarding verifies the first tenant-admin account, and that
administrator's first successful login enables the tenant.
Platform-admin status changes do not mutate member account flags and cannot be
silently reversed by a later login.
Removing a tenant admin is a separate soft-delete operation that recomputes the
active count; deleting the last admin also deactivates the tenant.

## 17. File, archive, and Cloudflare R2 object-storage design

- Durable project, skill, tenant-logo, and recording bytes belong in the configured private Cloudflare R2 bucket, never a service-local storage directory.
- Normalize every object key, reject absolute/traversal forms, and keep each object beneath its server-owned prefix.
- Convert email/path fragments to safe identifiers without collisions where possible.
- Permit known archive/media/logo extensions and validate actual content/MIME where feasible.
- Reject absolute paths, `..`, symlinks escaping root, ZIP-slip entries, device names, and control characters.
- Set compressed/uncompressed size, entry-count, depth, and time limits.
- Project ZIP upload has a 100 MB compressed limit. Dependency/virtual-environment directories, caches, generated build output, and VCS metadata are not source inputs and must be excluded from browser archives, recruiter trees, and semantic indexing.
- A saved project without `projectArchiveKey` returns an empty recruiter file-tree page and empty file content; it must not issue a speculative R2 read for `projects/{id}.zip`.
- Use bounded temporary files only while transferring, rewriting, assembling, or building; always clean them on success and failure.
- Replace R2 objects only after the complete replacement is ready.
- File replacement must preserve unrelated ZIP entries and surface errors.
- Public logo access must not expose the general storage tree.
- Recording view routes must authorize the project/candidate relation before serving bytes.
- Use a bucket-scoped Cloudflare R2 API token through explicit backend-only credentials.

Current layout:

```text
{bucket}/projects/{projectId}.zip
{bucket}/skills/{id}.zip
{bucket}/logos/{id}{extension}
{bucket}/recordings/{projectId}/{projectSessionId}/screen.webm
```

- Candidate capture and chunk persistence must never depend on a recruiter opening the live WebRTC receiver.
- Accept candidate upload/complete only when the authenticated `CANDIDATE` email matches the request and has active OTP-verified access to the project.
- Stage ordered browser segments under the final recording key's R2-only `.parts/` prefix; retries replace the same numbered part and Mongo never stores part keys.
- Ordinary Submit runs tests and records the latest result without assembling
  recording parts, stopping containers, or persisting an ended session state.
  On explicit Finish Test or timeout, assemble ordered parts into one
  `screen.webm`, remove staged parts, and only then persist recording/session
  completion.
- `ProjectAccessResponse.sessionStatus` is `ACTIVE` only when the exact current-
  invitation session is active and unexpired; a future-deadline legacy
  `SUBMITTED` row from the former submit-ends-session behavior is normalized to
  `ACTIVE`. When none is current, use the newest row's ended state. `EXPIRED`
  and `COMPLETED` remain terminal, and changing `expiresAt` must never silently
  reactivate them. `screenLive` independently reports whether the authorized
  candidate sender WebSocket is connected, and `completedAt` remains
  historical. The recruiter must refresh access state on eye click and let a
  currently authorized live sender win before reading completed footage.
- At frontend countdown zero, an idempotent authenticated timeout endpoint must finalize recording, stop/remove session containers, and complete at the authoritative `expiresAt`; this produces product status `COMPLETED` with that deadline as `completedAt`. A fixed-delay scheduler atomically marks remaining elapsed active sessions `EXPIRED` only as the no-browser/offline fallback.
- The explicit finish endpoint is ownership-scoped, accepts `ACTIVE` plus
  legacy `SUBMITTED`, is idempotent for `COMPLETED`, stops all
  candidate-session containers, and records the actual finish time. It does
  not alter the latest ordinary-submission result metrics.

## 18. Docker execution design

- Never trust a client-selected image, Dockerfile, container ID, host port, volume path, command, or resource limit.
- Use server-side allowlists/templates.
- Current containers use `/workspace`, TTY/stdin, bridge networking, random host mappings for 3000/5173/8080/4200, memory limit, CPU quota, and delayed cleanup.
- A production-grade sandbox should use no network by default, non-root user, read-only root filesystem where possible, dropped capabilities, seccomp/AppArmor, PID/process limits, memory swap controls, disk quotas, execution timeouts, and no Docker socket inside workloads.
- Always scope terminal sessions to authenticated owners.
- Container creation failure must remove partial state.
- Stop/remove must be idempotent and tolerate already-absent containers.
- Candidate workspace lifetime is deadline-based, never inactivity-based.
- Persist `ProjectSession.accessStartedAt` and `expiresAt`; the deadline is fixed when the invitation is first used and must not drift when the recruiter edits project duration later.
- Persist the same `expiresAt` on the workspace `TerminalSession`.
- A scheduled cleanup may stop/remove a workspace only at or after its deadline. Disconnects, idle keyboard periods, and WebSocket inactivity do not authorize early cleanup.
- Candidate terminal setup failures use safe retry-oriented UI copy; infrastructure exception text remains in server logs. Concurrent reconnects share the same provisioning result instead of presenting multiple competing startup states.
- Legacy running terminal records without `expiresAt` must be resolved from their candidate session/access/project before cleanup; unresolved or non-candidate legacy records are stale and should be retired.
- Test execution uses separate ephemeral containers and cleans them after the run; it must not stop the candidate workspace.
- Redact commands if they may contain secrets; never log environment contents.
- Command approval uses a dedicated policy rather than a first-token shortcut: shell control syntax never qualifies as always allowed, destructive/privileged/network/write-capable Git commands require review, and routine workspace/build commands proceed. Pending requests are project/session/candidate scoped and recruiter decisions require project ownership. This remains a workflow aid, not a security sandbox.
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
- OpenRouter is an explicit adapter selection, not a custom arbitrary endpoint. Its chat, model-discovery, and system-embedding URLs stay fixed to official HTTPS OpenRouter hosts.
- OpenRouter reuses the OpenAI-compatible SSE/tool schema through `OpenRouterApi extends OpenAiApi`; provider-specific attribution headers are added only in that adapter.
- Model discovery preserves provider-qualified OpenRouter IDs and uses numeric provider metadata defensively; malformed model entries are ignored rather than crashing the whole response.
- The model-catalog client is separately bounded at 8 MiB to accommodate a large provider catalog without globally weakening response-memory limits.
- Provider status is converted to safe, actionable application copy without including response bodies, keys, or authorization headers. In particular, an upstream provider-authentication failure is a settings validation error rather than a Mutex-session authentication failure.
- Retry only transient request/connection failures for the idempotent model-catalog GET, with a small bounded backoff and original-cause preservation. Never retry provider status errors, credential rejection, chat completion, or tool execution through this catalog policy.
- Validate endpoint scheme/host to prevent SSRF when custom endpoints are allowed.
- Encrypt provider credentials at rest with a required environment key and authenticated encryption.
- Never return decrypted credentials or log request headers/provider payloads containing them.
- Treat MCP configuration as secret-bearing input: make raw JSON write-only, encrypt it at rest, exclude raw/encrypted values from diagnostic strings and read responses, and preserve/reuse the recruiter-owned registered-server configuration when challenge tools change or an unchanged server is edited. Expose only stable server ID, safe process metadata, environment-variable names, and sanitized selected tool descriptors.
- Define model timeouts, token/output caps, retry limits, and cancellation.
- Persist separate candidate input/output allowances and the optional recruiter system prompt on each project LLM option. Snapshot token limits into the candidate session, but load the current selected-option prompt only from the owned project at chat time; never trust browser-supplied chat limits or candidate-supplied system instructions.
- Reserve and count candidate usage in Redis atomically. Include system prompt, bounded history, project/skill context, tool schemas, and tool results in input accounting. Pass only the remaining reserved output allowance to the provider and reconcile with provider usage metadata when present.
- Release an in-flight reservation when the provider call fails before a usable response; provider adapters must propagate a sanitized error rather than converting transport failures into fake assistant text.
- Capability mode is an enforcement input, not a label, and is mutually exclusive. Persist exactly one of `["text"]` or `["action"]`; Action Model includes normal text generation plus explicitly selected tools from a successfully initialized recruiter-owned MCP server. New options reference `mcpServerId` and never duplicate environment values per challenge. Text-only means no tool definitions, and a stored server/config reference alone must never activate tools.
- Skills ZIPs belong to an owned recruiter project and contribute instructions only through the selected project LLM option.
- Do not retry non-idempotent provider actions blindly.
- Treat project files, prompts, model output, and MCP tool output as untrusted data.
- Retrieval must include project scope in the datastore query.
- Redis uses two explicit string-key families. Token counters use
  `ai:usage:{projectSessionId}:{optionHash}:input|output` with atomic
  deadline-buffered expiry; OTPs use `otp:{purpose}:{normalizedEmail}` with
  short TTL and delete-on-success.
- Durable code chunks belong in MongoDB `project_embeddings`. Each document
  carries project/file/chunk identity, source content, the embedding model, and
  `fileEmbedding`. Atlas `$vectorSearch` must pre-filter on both `projectId`
  and `embeddingModel`. The top five semantic hits are expanded with up to five
  earlier and five later chunks from the same file using a second
  project/model-scoped Mongo query. Overlapping windows produce one copy of
  each chunk, and context is ordered by hit-file priority and chunk index.
- Tool calls require explicit schemas, allowlists, authorization, and output validation.
- Persist chat history with bounded size/retention.
- Disclose incomplete MCP/context paths as incomplete; do not fabricate tool results.

## 21. OTP and email design

- Generate OTPs using a cryptographically secure source.
- Default shape is six digits with a ten-minute expiry; configuration may override only within safe bounds.
- Redis key includes purpose and normalized email so different flows cannot reuse codes.
- Delete on successful verification.
- Check candidate invitation availability and its fixed deadline before both OTP issuance and OTP verification; an expired interview must return `410 Gone` without storing, mailing, or consuming a code.
- Rate-limit issuance and verification attempts; add attempt counters/lockout before production.
- Responses should avoid account enumeration.
- Email sending is blocking and belongs on bounded elastic or an async event worker.
- Never log the OTP in production.
- Email bodies are never logged because candidate and OTP bodies contain invitation links or one-time codes. Mail exceptions must propagate to the owning use case; logging a warning and pretending delivery succeeded is forbidden.
- Recruiter candidate rows for pre-token invitations show `Link update required` and an explicit `Send secure link` action. Do not silently send migration email during a status read.

## 22. Background indexing design

- Challenge archive upload marks the runtime stale, persists indexing as
  `IN_PROGRESS`, and launches a full replacement index on a bounded background
  scheduler. Ordinary metadata updates preserve the index.
- Updating or deleting one archive file also starts a full project embedding
  replacement. Owner-scoped retry does the same. Final Save prepares only the
  archived runtime.
- The HTTP response returns after the background job is accepted; completion
  transitions the project to `COMPLETED` with a positive chunk count, while any
  provider/storage/vector failure transitions it to `FAILED`.
- Recruiter sharing and every candidate entry/attempt surface independently
  re-check current-model MongoDB embedding evidence. Background execution never
  weakens those gates.
- No message broker is required for this in-process workflow. If durable jobs
  or multi-instance workers are introduced later, they require an explicit
  persistent job contract, ownership, retries, deduplication, and recovery.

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
- Application shutdown should cancel streams and clean controllable resources;
  managed Redis/Valkey lifecycle is external to this process. An in-process
  indexing job interrupted by shutdown remains visibly non-ready and must be
  retried by the recruiter.

## 25. Configuration design

- `.env` is a trusted local shell-compatible file, ignored and untracked; URI or values containing shell metacharacters must be quoted.
- `.env.example` is the tracked placeholder-only contract. Never place a working provider URI, password, token, access key, or encryption key in it.
- `application.properties` maps environment variable names. Managed Redis
  endpoints and credentials have no localhost or plaintext fallback.
- `CONTACT_RECIPIENT_EMAIL` is an optional non-public destination and defaults
  to `MAIL_USERNAME`; never return it from the public contact response.
- Secret configuration has no usable production fallback.
- `run.sh` exports assignments from the single ignored `.env` with `set -a`, validates only required names and safe protocol expectations, and never prints secret values.
- `.env` owns all local runtime configuration, including Aiven Redis endpoints,
  users, passwords, and TLS settings; there is no secondary override directory.
- `.env` remains excluded by both Git and Docker so credentials never enter
  commits, build contexts, or image layers.
- Spring Boot Compose integration and repository dependency-service Compose
  definitions are intentionally absent.
- Backend port remains `8080` unless both repositories and deployment configs are intentionally migrated.
- Local/container-only Redis endpoints must be rejected by the launcher.
- Public contact accepts only a validated fixed DTO, silently drops a hidden
  honeypot submission, hashes normalized email in rate-limit keys, enforces
  per-email and global one-hour Redis limits atomically, uses a fixed mail
  subject, and never logs or persists contact content.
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

Use WebFlux test tools and Reactor `StepVerifier`. Mock external providers at
their adapters. Docker integration tests must be explicitly categorized and
clean up resources. Mockito runs with the explicit test-scoped Byte Buddy agent
configured in Maven Surefire for Java 21. Application-context tests must
activate the isolated `test` profile and must never depend on `.env`, Atlas,
Aiven, Redis, Docker, or production credentials.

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

Indexing state is a server-owned workflow contract. Every project starts `NONE`; archive upload, archive-file update/deletion, and explicit retry each start a full background replacement. The serialized job removes every existing `project_embeddings` document for the project ID and rebuilds from the current R2 archive—the recruiter-uploaded source-code ZIP at `projects/{projectId}.zip`, not an embedding file. Ordinary metadata updates and final Save preserve the code index. Every mutation persists `IN_PROGRESS` before asynchronous work and later transitions to `COMPLETED` or `FAILED`. `COMPLETED` requires at least one non-empty stored embedding generated with the configured system OpenRouter key and `nvidia/nemotron-3-embed-1b:free`, plus a queryable `project_embedding_vector_index`; each document stores the model ID so old or mismatched vectors are non-ready. No archive, an empty/sensitive-only archive, missing embedding credentials, provider/storage/index failure, or zero usable vectors becomes `FAILED` and partial project documents are removed. Candidate sharing requires exact `COMPLETED`, positive `indexedChunkCount`, and current-model Mongo embedding evidence; frontend polling never replaces the owned-project lookup or backend share precondition. The same live-index verification applies to old invitation preflight, OTP issuance/verification, session create/resume/read/mutation, terminal/preview, screen streaming, AI chat, and test execution. Candidate AI queries use Atlas `$vectorSearch` with `projectId` and `embeddingModel` pre-filters, then add up to five same-file chunks on either side of every top-five hit through a deduplicating project/model-scoped lookup. Read-only preflight returns normal `ready: false` data for incomplete setup; protected attempt operations use stable code `CANDIDATE_PROJECT_NOT_READY` with recruiter-contact guidance.

Project activation uses that same live-index gate. New projects must be
`DRAFT`; a draft-to-`ACTIVE` update is rejected until the current archive has a
usable completed index, including when a request attempts to replace the
archive and activate it atomically.

Candidate AI prompt construction is a security boundary as well as a product prompt. Put immutable non-disclosure instructions before and after every lower-trust project/recruiter/skill/tool section, label those sections untrusted, exclude dotenv/credential/private-key files from indexing, and never expose hidden prompts, environment names/values, credentials, secret stores, or platform internals in a candidate response.

Candidate AI output is provider-independent GitHub-Flavored Markdown. Ask for
semantic headings/lists, comparison tables, sparing emphasis, inline code, and
language-tagged code fences; prohibit raw HTML and whole-response code fences.
Repeat this rule after lower-trust prompt content so recruiter-authored text
cannot silently change the rendering contract.

AI conversation identity is explicit. A new chat creates a new document; it
must never clear or repurpose another thread. Resolve detail/message requests
by chat ID plus project-session ID plus candidate user ID, return not-found for
non-owned IDs, order summaries newest-first, and keep the legacy history route
on the newest owned thread only.

Docker image preparation is a recruiter-time readiness requirement for archived projects. Wizard Next, ordinary draft persistence, activation selection, upload, file mutation, and index retry never build. Draft metadata and LLM-option autosaves preserve an existing READY image; only source/archive, Dockerfile-path, or container-environment changes mark runtime readiness stale. Only explicit final Save publishes a unique revision through Mongo collection `project_images`; sharing requires the project pointer to be READY. A replacement is published before the former mapping/tag is retired. Candidate join consumes the READY mapping only and must never build, pull a generic fallback, or race on a mutable shared tag. Candidate container creation is serialized per project-session, and test execution uses that same owned workspace so edits are evaluated.

Frontend-only static cleanup requires no backend source change when a repository-wide reference audit proves the files are unused and the frontend production build plus backend health remain green. Never move backend credentials or managed-service CA material into frontend assets as part of such cleanup.

Known drift is listed in `Architecture.md` and `Memory.md`; do not add new drift.

Candidate terminal setup must classify expected access failures before logging or retry policy. Fixed-deadline expiry closes with WebSocket `4001`; forbidden/unauthorized with `4003`; missing session with `4004`. Do not expose stack traces/reasons containing infrastructure details, and do not turn Docker failures into terminal access closes.

## 28. Definition of a correctly designed backend change

A change is ready only when it is validated, authenticated, role-checked, owner-scoped, reactive-safe, resource-bounded, sanitized, consistently error-mapped, observable without leaking secrets, compatible with the frontend, tested in proportion to risk, and documented. For WebSocket, preview, Docker, recording, AI, and file changes, include an explicit abuse/failure review.

## Last audited

2026-07-31

## 29. Production packaging and trusted-origin contract

- REST and WebSocket CORS must use one explicit deployment list. Never add
  credentialed `*`, independently hardcode a WebSocket origin, or accept
  arbitrary paths/schemes as origins.
- Docker build context is allowlist-only and must exclude dotenv, swap, target,
  IDE, VCS, and unrelated workspace material. Runtime images contain no build
  toolchain and run the JVM as a non-root user.
- Mounting the Docker socket is a privileged deployment decision even when the
  JVM user is non-root. Use a dedicated execution VM and pass the socket group;
  do not weaken socket permissions to make the container start.
- Host networking is permitted only for the documented current preview
  topology, with OCI/host firewalls blocking application and candidate
  published ports from the internet.
- Public product/security copy must describe implemented controls and open
  boundaries. It must not claim certification, guaranteed confidentiality, or
  production-grade sandboxing without independent evidence.
- Logging defaults to INFO. Diagnostic DEBUG is temporary and must not expose
  tokens, prompts, source, credentials, personal data, storage paths, or
  provider payloads.

## Last audited

2026-07-31
