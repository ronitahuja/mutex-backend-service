# Backend Non-Negotiable Working Rules

These rules govern every future task in `mutex-backend-service`. They protect runtime behavior, security boundaries, frontend compatibility, user work, and documentation continuity.

## 1. Begin every task with context and evidence

- Read all files in `anchor.md/` before editing.
- Read workspace-level `/Users/ronit/Startup/Mutex/.agents/AGENTS.md`.
- Read sibling frontend anchors for any contract or user-flow change.
- Run `git status --short` in both repositories.
- Preserve unrelated modified/untracked/deleted files; they belong to the user unless proven otherwise.
- Inspect source/config/tests that implement the requested behavior. Do not act from memory alone.
- Search with `rg`/`rg --files` first.
- Do not spawn/delegate unless the user or instructions explicitly request it.

## 2. Scope and change discipline

- Implement only the requested behavior and normal supporting changes.
- Do not rewrite unrelated code, assets, configuration, or history.
- Do not silently delete stale-looking files; verify ownership and relevance first.
- Use `apply_patch` for manual file edits.
- Formatting or bulk mechanical tools are allowed only when scoped to intended files.
- Never use destructive Git commands such as `git reset --hard` or `git checkout --` without explicit authorization.
- Never hide failures by weakening security, skipping validation, changing ports, or swallowing errors.

## 3. Local runtime rules

- `./run.sh` is the canonical developer entry point.
- Spring Boot runs locally on the laptop at port `8080`.
- Redis/Valkey runs on Aiven; no local dependency-service container belongs to
  the normal workflow.
- Kafka is not part of the application architecture. Keep Kafka libraries,
  configuration classes, `spring.kafka.*` properties, `KAFKA_*` environment
  variables, producers, consumers, and application-owned topics absent.
- Source and export only the trusted ignored shell-compatible `.env`; do not restore a secondary runtime override file or directory.
- MongoDB comes from `MONGODB_URI` in `.env`; do not add a local Mongo container unless explicitly requested.
- Keep required Atlas/Aiven-Valkey endpoints, users, and passwords in `.env`; keep
  stable non-secret defaults such as server port, Redis database/TLS, model
  name, SMTP host, and Docker socket in `application.properties`.
- Require Redis TLS; do not disable certificate or hostname verification.
- Reject `localhost`, loopback, or container-only Redis endpoints in the launcher.
- Do not restore the removed Compose definitions or Spring Boot Compose runtime integration without explicit user authorization.
- Dynamic terminal/execution containers still use the local Docker daemon and are independent of managed data services.
- A port-8080 conflict is resolved by identifying/stopping the exact stale process, not by changing the product port.
- Do not auto-kill an unidentified process.

## 4. Secrets and configuration rules

- Never display, log, copy, commit, or document `.env` values.
- Keep `.env` ignored and untracked; verify with `git check-ignore -q .env`. Track only placeholder values in `.env.example`.
- Keep `.env` to blank lines, comments, and valid shell assignment lines only. Reject and remove invisible or standalone Unicode characters before startup, and validate the file by sourcing it in Bash without printing values.
- Keep `.env` in both `.gitignore` and `.dockerignore`; never commit or copy credentials, encoded CA material, generated temporary certificates, or provider bundles into a Docker build context.
- Keep `.gitignore` UTF-8 so Git applies its rules.
- Treat any credential previously committed in `.env` as exposed and rotate it. Do not rewrite shared Git history without explicit coordination.
- Never hardcode JWT secrets, encryption keys, SMTP credentials, Mongo URIs, LLM keys, OTPs, or passwords.
- Refer to secret settings by environment-variable name only.
- Production-relevant secrets must be required and validated at startup; development fallbacks are debt, not precedent.
- Return a decrypted project LLM key only from the dedicated recruiter
  credential endpoint after both `RECRUITER` role and exact project-owner
  authorization. Never include it in general project/list responses,
  candidate contracts, logs, errors, or diagnostic strings.
- Do not put long-lived JWTs in URLs/query parameters.
- Configuration changes must update `application.properties`, startup docs, deployment expectations, and related anchors consistently.

## 5. Controller/service/repository rules

- Controllers own transport and validation, not business orchestration.
- Services own use cases, state transitions, ownership, and integration sequencing.
- Repositories own reactive persistence queries.
- DTOs are public contracts; Mongo models are internal storage shapes.
- Do not expose repository models directly when they contain or may grow sensitive/internal fields.
- Do not call a repository from an unrelated domain controller to bypass the owning service.
- Keep dependencies directed; avoid circular cross-domain service calls.

## 6. Reactive rules

- Preserve `Mono`/`Flux` end-to-end on request paths.
- Never call `.block()`, `blockFirst()`, `blockLast()`, `Thread.sleep`, or wait on a latch on the WebFlux event loop.
- Never manually `.subscribe()` inside request-serving service/controller code.
- Wrap unavoidable Docker SDK, ZIP, filesystem, SMTP, and legacy blocking work in `fromCallable`/`fromRunnable` on bounded elastic.
- Apply timeouts, cancellation, and concurrency bounds.
- Propagate errors; do not replace infrastructure failure with a misleading empty result.
- Scheduled boundary subscriptions must be explicit, idempotent, and fully error-handled.
- When touching existing blocking/manual-subscribe code, improve it if safely in scope and record remaining debt.

## 7. API contract rules

- Use lowercase resource paths and kebab-case for multiword segments.
- JSON fields use camelCase.
- Use `GET` for reads, `POST` for creation/non-idempotent actions, `PUT` for identified updates, `PATCH` for partial state, and `DELETE` for removal/deactivation.
- Ordinary JSON responses use `ApiResponse<T>` with success, message, optional stable error code, and data. `ApiException.code` must be exposed by the global handler so clients never have to classify recoverable authorization states from display copy alone.
- Return meaningful HTTP statuses; do not encode genuine errors in a successful `200` response.
- Streaming, binary, multipart, WebSocket, and preview routes must clearly document their special format.
- Validate all bodies/query/path/multipart inputs.
- Keep routes/methods/body/response/status synchronized with the sibling frontend.
- Search every frontend consumer before changing a public contract.
- Never add a temporary duplicate route without an explicit compatibility/removal plan.

## 8. Authentication rules

- Protected REST endpoints require verified Bearer JWT authentication.
- Validate signature and expiry before using claims.
- For account principals (`ADMIN`, `TENANT_ADMIN`, and `RECRUITER`),
  resolve the authenticated subject against its active account repository before
  accepting the request. A still-cryptographically-valid token for a
  deactivated account is not usable.
- Tenant-admin and recruiter tokens must also match the persisted account role
  and require `email_verified=true`; do not trust a role or verification claim
  when current persistence disagrees.
- Resolve tenant scope from a configured tenant subdomain in the trusted
  request Origin, falling back only to the same-origin Host. Never accept a
  tenant ID or custom tenant header as browser-selected routing input.
  Tenant-admin/recruiter/candidate/onboarding JWT tenant claims must match the
  resolved `tenant_settings._id` and the current persisted account/access.
- Resolve current `tenant_settings.is_tenant_active` for every authenticated
  tenant-admin, recruiter, and candidate request. Candidate JWTs must carry
  server-issued `tenantId`, `projectId`, and `projectAccessId`; reject legacy
  unscoped candidate tokens.
- Validate tenant activity during public invitation preflight, OTP send, and
  OTP verification before creating or consuming an OTP. Use stable
  `TENANT_INACTIVE` response code and safe contact-administrator copy.
- Derive candidate branding only through invitation access → owned project →
  recruiter account → canonical `tenant_settings`. Public preflight may expose
  only the company name, public logo key, and allowlisted theme color; it must
  never accept a tenant ID or branding value from the candidate.
- Authenticated candidate profile branding must resolve the current
  `tenant_settings` through the server-issued `CandidateRequestScope.tenantId`;
  never trust stale client branding or a browser-supplied tenant ID.
- Keep authorization policy compositional in `TenantAccessService` plus the
  central filter/transport handlers. Do not implement auth through a shared
  controller/service superclass or constructor side effects: reactive work
  must execute for every request/subscription and non-controller transports
  must enforce the same policy.
- Keep account and limited-purpose expirations separate: recruiter/tenant/admin may use the approved 30-day account TTL, while candidate/onboarding remain short-lived and candidate access still ends at the assessment deadline.
- Build authorities only from verified claims.
- Derive account ID/email/role from authenticated context, never request payload.
- Enumerate public authentication operations by exact method/path. Do not make
  `/api/auth/**` public merely because login and candidate invitation entry
  live below that prefix.
- Keep website contact limited to exact `POST /api/public/contact`. Validate
  bounded fields, drop honeypot submissions, hash normalized email for Redis
  rate keys, apply per-email/global limits atomically, and never log or persist
  contact content.
- Apply distributed, expiring Valkey limits to every deliberately public
  credential operation: platform/tenant/recruiter login, candidate OTP send
  and verify, and signed onboarding. Hash normalized emails and opaque tokens
  before constructing keys. If the limit store is unavailable, fail closed
  with a stable dependency response instead of silently removing the control.
- Keep admin, tenant, recruiter, and candidate matchers separate.
- Keep `anyExchange().denyAll()` as the fallback. Every new route must declare
  a public or role-specific policy before it is reachable.
- Onboarding tokens authorize onboarding only.
- Passwords are strongly hashed and never returned/logged.
- Do not assume frontend route guards provide security.

## 9. Authorization and ownership rules

- Role permission alone is never enough for user-owned or tenant-owned data.
- Except for deliberately platform-global admin data, every tenant-owned Mongo
  document must persist the canonical `tenant_settings._id` in `tenantId`.
  Every request-path repository query must include that `tenantId` together
  with the record/owner/access predicate; never fetch by ID or email globally
  and post-filter in application code. Child records must also match the
  tenant of their parent project or project session.
- Tenant context is server-derived: trusted Origin first, same-origin Host as
  fallback, unique `tenant_settings.subdomain`, then canonical settings `_id`.
  Require equality across request tenant, JWT tenant, persisted account/access
  tenant, and resource tenant. Do not accept a body, query parameter, or custom
  client header as a tenant selector.
- Candidate access must match the token's exact `projectAccessId`, project,
  normalized email, an active OTP-verified started `ProjectAccess`, the
  session's `accessStartedAt`, explicit active session status, and a future
  `expiresAt`.
- Recruiter access must match `Project.ownerId`.
- Tenant recruiter management must match `RecruiterUser.tenantId`.
- Only `TENANT_ADMIN` may list, create, or deactivate tenant recruiters.
  `ADMIN` may create/manage platform admins and onboard tenant admins but must
  receive `403` from tenant recruiter APIs. Recruiter creation derives
  `tenantId` and `createdBy` from the authenticated active tenant account,
  never from request data. It accepts no password: persist the recruiter
  pending/unverified and let the signed onboarding link set the recruiter-
  chosen password.
- Candidate access must match the exact active verified `ProjectAccess` ID
  carried in the server-issued token; an email/project match alone is
  insufficient when a candidate has multiple invitations.
- Recording, chat, terminal, AI, file, execution, and preview access must resolve the same authorized project relationship.
- Candidate runtime features must use the same active-session predicate:
  candidate invitation scope, canonicalizable `ACTIVE` status, and a non-null
  future fixed deadline. Normalize case-insensitive manual/legacy `active`
  data to canonical `ACTIVE`. A future-deadline legacy `SUBMITTED` row created
  by the former submit-ends-session flow is the sole compatibility exception
  and normalizes to `ACTIVE`; never reactivate `EXPIRED`, `COMPLETED`, or an
  elapsed submission merely because a deadline was edited.
- Admin access requires an active admin token; do not accept an `ADMIN` string from input.
- Prefer queries that include ID, owner/tenant, and `active = 1`.
- Add tests for authenticated wrong-owner access; a role-only test is insufficient.

## 10. WebSocket rules

- Only the exact mapped terminal and screen handshake paths may pass the HTTP
  upgrade layer. Every mapped handler must authenticate and authorize before
  allocating state or forwarding frames; upgrade permission is not
  application authorization.
- Authenticate each handshake with a mechanism the handler actually validates.
- Recruiter screen receivers must re-check the persisted active recruiter,
  verified email, persisted recruiter role, active tenant, and project
  ownership.
- Never trust email, role, project ID, or sender identity from socket URL/frame.
- Bind verified identity to the authorized project/session before accepting frames.
- Restrict allowed origins to the same explicit trusted-origin patterns as
  REST; never use a wildcard for credential-bearing sockets.
- Validate message type, encoding, and size; rate-limit signalling/input.
- Release mappings, sinks, Docker streams, and peer state on close/error/timeout.
- Candidate terminal expiry must be evaluated through the shared authorized-session service and closed with stable private code `4001`; access/missing-session closes use `4003`/`4004`, and tenant deactivation uses `4008`. These terminal closes must not provision Docker or be logged/retried as infrastructure failures.
- Do not log terminal/screen frame content or tokens.
- Any terminal/screen change must include an ownership threat check.

## 11. SSE rules

- Authenticate and owner-scope streams before creating them.
- Native `EventSource` cannot attach an Authorization header; do not pretend the normal REST token interceptor covers it.
- Use a short-lived purpose ticket, safe cookie, or fetch-stream solution; never expose a long-lived JWT in query logs.
- Bound buffers and slow-consumer behavior.
- Support cancellation and heartbeat/reconnect semantics where necessary.
- Emit structured events rather than human log strings.
- Keep AI `POST /message` and notification `GET` client behavior aligned with backend reality.
- AI provider readers must normalize raw `data:` frames and already-decoded event data. Never silently filter every provider event and complete with an empty HTTP 200.
- Send browser-facing model chunks inside a structured JSON event field so leading spaces/newlines remain content rather than SSE delimiter syntax.

## 12. CORS and origin rules

- Allow only trusted frontend origins.
- Credentialed REST CORS must never use `*`.
- Keep development origins explicit (`localhost:3000`, `localhost:5173`) and deployments configurable.
- Match WebSocket origins to the same trust policy.
- Verify preflight for new methods/headers.
- Do not broaden origin access to solve a local client bug.

## 13. Validation and sanitization rules

- Apply Jakarta validation and service-level normalization.
- Trim names; compact profile names remain 2–120 characters.
- Normalize email before uniqueness/ownership comparisons.
- Candidate invite and revoke must use the same trimmed locale-independent lowercase email. Candidate OTP/login must accept only a valid opaque invitation token (plus OTP for verification), resolve email/project from the matching active access row, and never accept either identity from the client.
- Invitation tokens are 32 random bytes encoded as unpadded base64url. Persist/query only SHA-256 hashes, exclude the hash from JSON/diagnostic strings, never log/store the raw token, and rotate the token/hash before every delivery retry.
- The post-OTP session lookup must remain scoped to project ID, normalized candidate email, and `active = 1`, ordered newest-first. Do not restore the former explicit query containing an undeclared `?2` status parameter.
- Bound numeric values, dates, timer seconds, token counts, ports, message lengths, archive sizes, recording sizes, and pagination.
- Persisted collection reads must be server-paginated with `PageResponse`;
  frontend slicing of an unbounded backend result is not pagination. Use
  `PageSpec` validation, endpoint-specific sort allowlists, escaped search, a
  stable `_id` tiebreaker, and a maximum page size of 100.
- Keep cursor feeds explicitly bounded and document any non-paginated
  configuration/operational aggregate. Background full-tree indexing is
  permitted only with enforced archive entry limits.
- Validate enum/status/provider/test/capability values against controlled sets.
- Never accept client owner/tenant/user/role/active/verified/container/storage fields as authoritative.
- Return sanitized DTOs and safe errors.

## 14. Persistence rules

- Use reactive repositories on reactive paths.
- Normal reads filter inactive records.
- Update timestamps consistently.
- Respect unique constraints and translate races to conflict responses.
- Add indexes for owner/project/email/status/time queries that become frequent.
- Do not grow embedded arrays without bounds/retention/pagination.
- Keep state values controlled rather than arbitrary strings.
- Schema changes need migration/backward compatibility consideration.
- Every active user collection (`admin_users`, `tenant_users`, and
  `recruiter_users`) persists both canonical boolean fields
  `email_verified` and `phone_verified`. Missing values default to false.
  Email onboarding may set only `email_verified`; never imply phone
  verification without a real phone-verification flow.
- Phone verification is deferred future scope. Until an explicit phone
  verification phase exists, `phone_verified=false` must not block login,
  onboarding, tenant/recruiter access, candidate invitations, or interviews.
  Do not add placeholder SMS/OTP behavior.
- Do not mix Docker state into `ProjectSession`; `TerminalSession` owns it.

## 15. File, ZIP, logo, and recording rules

- Keep durable object keys under their server-owned R2 prefixes; keep temporary/build paths under their generated task directory and prove extracted paths remain there.
- Cloudflare R2 is the only durable object-storage provider. Use canonical `projectArchiveKey`, `skillArchiveKey`, and `storageKey` domain fields. Do not add AWS environment variables, AWS services, provider-mismatched S3 field names, or a service-local durable storage directory. The S3-compatible SDK may exist only inside the R2 adapter and its focused tests.
- Reject absolute paths, traversal, ZIP slip, symlink escape, unsupported types, control characters, and expansion bombs.
- Enforce request, entry, expanded archive, file, chunk, and total recording limits.
- Perform atomic writes and clean partial files.
- Keep blocking I/O off the event loop.
- Public resource mapping may expose tenant logos only, never archives or recordings.
- Tenant create/update must reject a blank tenant-admin display name, email,
  phone, company name, or theme. Create requires a supported image logo;
  update may retain the existing stored logo. Accept only the documented
  tenant theme allowlist and never persist an arbitrary client CSS color.
- Every recruiter branding read must derive the current tenant from the
  authenticated recruiter's `tenantId`; the request cannot select a tenant.
  Do not expose a recruiter branding write endpoint. Organization settings
  writes belong only to the authenticated tenant-admin contract and the
  platform-admin tenant-maintenance contract.
- The unique `TenantSettings` document `_id` is the canonical tenant ID and the
  branding source of truth for every tenant admin and recruiter in the tenant.
  Never store a second tenant-ID field in `tenant_settings` or maintain
  per-account company/logo/theme copies.
- Tenant-admin branding writes must derive the tenant from the authenticated
  tenant-admin subject and its persisted `TenantUser.tenantId`, accept only
  company name/theme/optional logo, and preserve account identity,
  verification, role, active state, and audit provenance.
- Tenant-admin self-profile writes may change only that account's validated
  display name and must not modify the shared `tenant_settings` document.
- Persist tenant administrator count and tenant lifecycle state only in
  `tenant_settings` as `number_of_admins` and `is_tenant_active`.
- Platform-admin organization CRUD and tenant-admin account CRUD are separate.
  Create exactly one `tenant_settings` document per tenant. A tenant-admin
  create request must reference that document's `_id` and must not accept
  company/logo/theme fields. A platform-admin edit may reassign the account to
  another existing settings `_id`, but it must not mutate shared branding and
  must atomically recount both tenants. A source with no remaining active
  administrators becomes inactive.
- Every tenant-admin/recruiter login and Bearer-token validation must require
  the current shared tenant to be active. Account existence alone is
  insufficient.
- New tenant documents start with zero administrators and remain inactive.
  After at least one administrator is assigned, the tenant activates only
  when the first tenant admin successfully logs in. A platform-admin
  deactivation must remain authoritative on later logins. Removing one of
  several admins decrements the count; removing the last active admin must
  also deactivate the tenant.
- Platform-admin tenant reactivation must fail when no active tenant admin
  exists. Whole-tenant deactivation must preserve member rows so an authorized
  reactivation can restore access.
- Recording view/list/upload must validate project/candidate/recruiter relationship.
- Candidate recording starts/persists independently of recruiter live viewing. Upload/complete routes require `CANDIDATE`, JWT/request-email equality, and active OTP-verified project access.
- Persist unique capture-scoped chunks continuously and list sessions with uploaded chunks even before completion. Submission must flush/finalize recording before the project session becomes submitted.
- Access responses must derive project-session status independently from latest submission time and include current authorized screen-sender presence. Any connected sender or unexpired active session wins as live; old footage must never override it. Candidate resume/read and sender authorization must atomically restore `EXPIRED` to `ACTIVE` when its fixed deadline is future, while a missing/past deadline remains non-live. Recording metadata selects the newest completed row with parts only after live is unavailable.
- Never return host filesystem paths.
- Preserve current files unrelated to the requested archive mutation.

## 16. Docker and execution rules

- Never accept arbitrary image, container ID, host port, volume, runtime resource limit, or Docker command from a client.
- Apply server-controlled images/templates and port allowlists.
- Always authorize the project/session before container lookup/create/attach/preview.
- Candidate preview may forward only server-approved mapped application ports.
  Strip the Mutex Bearer token, cookies, proxy credentials, and hop-by-hop
  headers before sending a request into candidate-controlled container code.
- Treat current bridge networking and command allowlist as known risks, not secure isolation.
- Always-allowed terminal commands must be decided by the centralized policy. Shell chaining, pipes, redirects, command substitution, destructive/privileged/network commands, and write-capable Git operations must not bypass recruiter review merely because their first token looks harmless.
- Pending approval reads and decisions require the authenticated recruiter to own the request's project. Never authorize a decision from the session ID alone.
- Aggregate approval/message notification reads must derive the project set
  from the authenticated recruiter; client-supplied project identifiers are
  never ownership proof.
- Apply CPU, memory, time, output, process, disk, and concurrency limits.
- Run workloads non-root with least capabilities and restricted network for production.
- Remove partial/orphan resources on every failure/cancellation.
- Stop/remove operations must be idempotent.
- A candidate workspace inherits the fixed `ProjectSession.expiresAt`; never stop it for inactivity or a browser disconnect before that deadline.
- Scheduled deadline cleanup must remain active, safe, idempotent, and observable.
- Build project images only from recruiter-authorized final Save. Ordinary create/update, Next, activation selection, upload, file mutation, and index retry must not invoke Docker. Persist immutable revision mappings in `images`; never build, pull a fallback, or reuse a mutable shared tag during candidate join.
- Ordinary metadata or project-owned LLM-option draft updates must not reset a READY image. Invalidate runtime readiness only for source/archive, Dockerfile-path, or container-environment changes; final Save remains the only publisher.
- For archived challenges, treat runtime readiness as `imageStatus == READY`
  plus a non-empty `currentImageId`. Sharing must reject a READY label without
  its published immutable mapping.
- Create a recruiter-owned MongoDB `DRAFT` before opening the New Challenge
  wizard. Return its real ID, keep ordinary draft updates owner-scoped and
  Docker-free, and leave failed/abandoned drafts listable and resumable. Before
  any draft-to-`ACTIVE` update, call the authoritative usable-index check;
  reject activation when indexing is absent, `IN_PROGRESS`, `FAILED`, has zero
  chunks, lacks a current-model MongoDB project embedding, or accompanies a
  new archive reference.
- Recruiter project dotenv content is write-only secret configuration: validate/bound it, encrypt it at rest, serialize neither ciphertext nor revision, exclude it from archives/workspaces/image layers/logs, and snapshot the encrypted value only in the internal immutable image mapping. Candidate/recruiter reads expose only a configured flag; container creation may decrypt only the READY mapping selected for that authorized session.
- Candidate file trees and direct content APIs must hide/reject the generated
  Mutex runtime Dockerfile and dotenv-style filenames. Remove the generated
  runtime Dockerfile from the final visible workspace.
- Treat runtime environment injection as process-visible by container semantics. Require recruiter review for obvious environment-inspection commands and use only assessment-scoped, short-lived credentials; never claim the command policy can hide a secret from arbitrary untrusted code executing in the same container.
- Publish a replacement mapping before retiring/removing the old tag. A failed replacement must not silently publish stale code as current.
- Serialize project builds per project and candidate container provisioning per project-session.
- Coalesce concurrent candidate-container requests into one shared reactive operation. Do not queue one blocking permit/thread or one Docker create/inspect sequence per reconnecting WebSocket.
- Run automated tests in the candidate's owned running workspace so evaluation observes candidate edits; never replace or stop that workspace before its deadline.
- Never mount the host Docker socket into execution workloads.
- Hidden tests and expected results must not reach candidate output.

## 17. AI and provider rules

- Provider differences stay behind `LlmApi` adapters.
- OpenRouter traffic uses only fixed official HTTPS endpoints unless a future reviewed configuration explicitly changes that policy; never accept a browser-supplied OpenRouter host.
- System indexing and semantic retrieval use only the required ignored `OPENROUTER_API_KEY` and fixed `nvidia/nemotron-3-embed-1b:free` model. Never substitute a recruiter/project chat credential. Persist the embedding-model ID with every MongoDB project-embedding document and reject mismatched or legacy-model vectors from readiness and retrieval.
- Preserve provider-qualified OpenRouter model slugs exactly.
- Keep provider model-catalog response buffering explicitly bounded and local to the catalog client; do not globally remove WebClient memory limits.
- Consume/release each non-success provider response exactly once, log only safe status/type metadata, and never log provider response bodies that may contain sensitive details.
- Never propagate an upstream provider 401 as a local Mutex API 401. Translate it to a provider-settings validation error so the frontend's session-expiry interceptor does not log out a valid Mutex user.
- The OpenRouter catalog GET may retry one `WebClientRequestException` after bounded backoff. Keep status errors and non-idempotent provider operations outside that retry filter, and rethrow the original transport failure when the retry is exhausted.
- Encrypt credentials at rest with required secure configuration.
- Never log or return provider keys, authorization headers, or decrypted settings.
- Validate custom endpoints against SSRF and scheme/host policy.
- Enforce provider timeout, output/token cap, cancellation, and bounded retry.
- Scope chat history/index/context by authorized user and project.
- Treat prompts, code, responses, and MCP output as untrusted.
- Tool calls require explicit schema, allowlist, authorization, and output handling.
- Never initialize MCP, advertise a tool schema, or execute a tool unless the persisted option contains the `action` capability and the exact tool name appears in its persisted `allowedTools`.
- Resolve `mcpServerId` only through the active tenant/recruiter-owned registry record associated with the owning project. Decrypt its saved configuration only for authenticated rediscovery or candidate runtime; intersect challenge-selected names with registered and currently live tools before advertising or executing anything.
- Persist exactly one AI capability mode. Missing/empty input normalizes to `text`; legacy valid input containing both `text` and `action` normalizes to `action`; unsupported values are rejected. Action includes ordinary text generation plus approved tools, so never persist both flags.
- Normalize the optional project LLM `systemPrompt` at the recruiter write boundary: blank becomes null, surrounding whitespace is trimmed, and non-blank content must be no more than 8,000 characters. Never include it in `LlmOptionPublic`, candidate settings, logs, or errors.
- Compose the saved recruiter prompt through `CandidatePromptPolicy` on every provider request and repeated agentic tool turn. Recruiter instructions may add challenge-specific guardrails but remain lower trust than the immutable platform confidentiality and output-format policies; candidate input must never replace the provider system instruction.
- Never accept token allowances from a candidate chat request. Load input/output limits from the project-owned LLM option and update only candidate-session/option-scoped Redis usage counters.
- Preserve the Redis key contract:
  `ai:usage:{projectSessionId}:{optionHash}:input|output` and
  `otp:{purpose}:{normalizedEmail}`. Keep their documented
  deadline-plus-buffer and OTP TTL/deletion behavior. Use `SCAN` with returned
  numeric cursors for operations; never use `KEYS *` on production or manually
  mutate application-owned values.
- Store embeddings only in MongoDB `project_embeddings`. Every semantic query
  must execute Atlas `$vectorSearch` with both `projectId` and
  `embeddingModel` pre-filters. Never load every vector into application memory
  for local similarity sorting.
- Expand each of the five vector-search hits with at most five preceding and
  five following chunks from that hit's file. The neighbor lookup must repeat
  `projectId` and `embeddingModel` constraints, clamp negative indexes to zero,
  and deduplicate overlapping windows before prompt construction.
- Every provider adapter must receive the remaining reserved output allowance at runtime; do not restore hard-coded completion limits.
- MCP discovery/configuration must remain recruiter-authenticated. Treat command allowlisting as a limited guardrail rather than a complete process sandbox.
- MCP registry reads must return only safe metadata: never raw connection JSON, environment values, or ciphertext. Register environment values once, encrypt them at rest, and reuse the stored configuration when challenge tool selections or unchanged server metadata are edited.
- Do not claim unfinished large-project/RAG context behavior works.
- Keep frontend stream/body/settings contracts synchronized.

## 18. OTP, email, and rate-limit rules

- Render application mail through the shared HTML/plain-text email template;
  do not introduce feature-local raw HTML or duplicate layouts.
- For every tenant-originated message, derive company name, theme, logo, and
  tenant link from canonical persisted `tenant_settings`. Never accept email
  branding, tenant ID, or link host from a public/candidate payload.
- Only server-allowlisted theme colors may enter inline email CSS. HTML-escape
  all tenant, project, user, and message content and reject CR/LF in mail
  headers.
- Keep the R2 bucket private. Prefer bounded inline raster logos and use only
  the exact backend public-logo route as the SVG/oversize fallback. A logo
  read failure must retain tenant name/color branding without leaking storage
  errors or object credentials.
- Keep all blocking SMTP and logo-stream work on bounded elastic and propagate
  provider delivery failures to the owning workflow.

- OTPs are purpose/email scoped, expiring, securely generated, and deleted after success.
- Never log OTP values in production.
- Enforce bounded issuance and verification attempts in shared Valkey before
  sending or checking an OTP.
- Prevent cross-purpose OTP reuse.
- Avoid account enumeration in responses.
- Move SMTP work off the event loop.
- Do not leak mail-provider details to clients.
- Candidate access is `PENDING` before mail, `INVITED` only after successful delivery, and `DELIVERY_FAILED` after a propagated mail error. Failed delivery is retryable; active Invited/Joined access is idempotent and must never be resent or have OTP/start state reset.
- Invitation delivery must save the new token hash before sending the link. OTP Redis purpose must include that token hash so a code cannot be reused after token rotation.
- Access-list reads are side-effect free. A legacy unjoined row without a token hash reports `LINK_UPDATE_REQUIRED`; only an explicit recruiter share/resend request may rotate in and email its secure link.
- For an already-started candidate invitation, check `startedAt + estimatedMinutes` before generating/emailing an OTP and again before verifying it. Return `410 Gone` when expired; do not create, send, verify, or consume an unnecessary code.
- Never swallow mail exceptions or log email bodies. Return a safe dependency error after persisting delivery failure.

## 19. Background indexing rules

- Archive upload persists `IN_PROGRESS` and starts a full replacement index.
  Updating or deleting any archive file and the owner-scoped retry endpoint do
  the same. Each serialized job deletes every `project_embeddings` document
  with that project ID before rebuilding from the current R2 archive. Ordinary
  metadata updates preserve the existing code index.
- Persist `IN_PROGRESS` before returning acceptance to the recruiter and run
  embedding creation away from the request path on a bounded scheduler.
- Serialize background index mutations per project so an older rebuild
  cannot race a newer edit. Final Save prepares Docker only and must not start
  a redundant full re-index.
- Transition every terminal outcome to `COMPLETED` with a positive chunk count
  and queryable Atlas vector index, or `FAILED`; delete partial project
  documents and never leave a failed provider/storage/index call looking ready.
- Keep recruiter sharing and candidate authorization dependent on current-model
  MongoDB embedding evidence, not merely a background-task submission.
- In-process background work is not durable across application shutdown.
  Interrupted `IN_PROGRESS` projects remain non-shareable and require an
  explicit recruiter retry.

## 20. Error and logging rules

- Use centralized typed error translation.
- Distinguish validation, authentication, authorization, absence, conflict, dependency, and internal failure.
- Log a safe correlation/request ID and resource identifiers once at the appropriate boundary.
- Never log JWTs, passwords, OTPs, `.env`, provider credentials, encryption material, full code, recordings, or raw sensitive payloads.
- Do not expose stack traces, Mongo queries, host paths, Docker internals, or provider bodies.
- Do not catch broad exceptions and return empty data without a defined product reason.

## 21. Testing and verification rules

- At minimum run `cd main && ./mvnw -q -DskipTests compile` for backend source changes.
- Run focused/full tests proportional to risk.
- Preserve the explicit test-scoped Byte Buddy Java agent in Maven Surefire; Mockito must not depend on dynamic self-attachment on Java 21.
- Keep context smoke tests on the `test` Spring profile with loopback-only
  placeholders and no dependency on live Atlas/Aiven/Docker services.
- Never add real endpoints, credentials, certificates, or copied `.env` values to test resources. Report any actual environmental failure precisely; do not claim tests passed when they did not.
- New API tests cover happy, invalid, unauthenticated, wrong-role, wrong-owner, inactive/missing, conflict, and dependency failure.
- WebSocket/SSE/preview tests cover authentication, origin, ownership, disconnect, and cleanup.
- File tests cover traversal, ZIP bomb/limits, malformed archive, and partial-write cleanup.
- Docker tests verify resource settings, timeout, cancellation, and no orphan.
- AI tests verify secret omission, scope, timeout, and stream failure.
- Inspect `git diff --check` and final status before commit.

## 22. Git and push rules

- Commit only files intentionally changed for the task.
- Do not include unrelated user asset/source changes.
- Never force-push unless explicitly requested and justified.
- Do not amend someone else's commit without explicit request.
- Verify branch and remote before pushing.
- If both repositories change, use separate coherent commits and report both hashes.
- A push request authorizes the expected `git push`, not unrelated cleanup or history rewriting.

## 23. Documentation rules

- Update relevant anchors and affected `docs/` deep dives whenever code/runtime/contract/security/status changes; documentation updates are part of task completion.
- `Architecture.md`: current implementation/topology/contracts/debt.
- `Design.md`: engineering and security standards.
- `PRD.md`: user/product requirements and acceptance criteria.
- `Phases.md`: delivered/partial/future status and gates.
- `Rules.md`: non-negotiable constraints.
- `Memory.md`: concise but complete future-session handoff.
- Never copy secret values.
- Keep exact route/file/config names and audit date.
- Keep known debt visible until verified fixed.
- Update frontend anchors too when its consumer or behavior changes.
- Update the matching frontend/backend deep-dive documents whenever a cross-service contract or user flow changes.
- Keep indexing/share enforcement server-side: sharing requires exact `Project.indexingStatus == "COMPLETED"`, positive `indexedChunkCount`, and a current-model `project_embeddings` document with non-empty content and `fileEmbedding`. A frontend loader, inert page, local count, or manually edited status is never authorization and must not weaken the owned-project backend check.
- Apply that same authoritative live-index gate to existing invitations and candidate attempt surfaces. Read-only invitation preflight returns `ready: false` as normal success data and must not generate warning logs. OTP send/verify and candidate session, terminal/preview, screen, AI, and test authorization return stable candidate-safe code `CANDIDATE_PROJECT_NOT_READY`. Never expose datastore, embedding-provider, credential, or internal indexing details.
- Candidate access endpoints return sanitized `ProjectAccessResponse` product
  state, terminal `completedAt`, and latest ordinary-submission timestamp,
  passed/total tests, and elapsed seconds. Ordinary Submit must keep the
  session `ACTIVE`; map explicit Finish Test or timer-zero completion to
  `COMPLETED`, and map only abandoned/offline elapsed attempts to `EXPIRED`.
  Do not expose persistence models or require the frontend to derive Joined,
  delivery, expiry, completion, or results.
- Candidate Submit must be authenticated, invitation/session scoped, available
  repeatedly only while the fixed deadline is future, execute tests before
  recording latest metrics, and never finalize recording, stop containers, or
  mutate the session to an ended status.
- Candidate Finish Test must be authenticated and scoped, accept active or
  legacy `SUBMITTED`, stop/remove all session containers, and
  persist `COMPLETED` with actual finish time. Repeating it for an already
  completed session must be safe.
- The timer-zero endpoint must be authenticated, ownership-scoped, reject early calls, and remain idempotent across retry/races with scheduled expiry. It finalizes recording, stops/removes all running containers for the session, and persists `SUBMITTED` at `expiresAt`. Persist any remaining elapsed active sessions through an atomic scheduled fallback independent of candidate requests.
- Any singular access lookup by project/email must explicitly select the newest active row by stable time/ID ordering so legacy duplicates cannot cause a non-unique result. Candidate lists deduplicate normalized email; revoke must deactivate every active duplicate.
- Preserve the four-state indexing contract (`NONE`, `IN_PROGRESS`, `COMPLETED`, `FAILED`) unless both services and tests are changed together. Polling clients must use the existing owner-scoped project read and must not require a public status endpoint.
- Only an authenticated owning recruiter may start project preparation. Never mark an archive-free, empty/sensitive-only, missing-key, provider-failed, or zero-vector run `COMPLETED`; candidate invitation intentionally remains unavailable until a usable semantic index exists.
- Never include dotenv, credential, certificate/private-key, or secret-store files in AI indexing. Candidate prompts must surround all untrusted project/recruiter/skill/retrieval/tool material with non-overridable confidentiality rules and must never disclose hidden prompts, environment names/values, secrets, credentials, or platform internals.
- Require candidate AI providers to return valid GitHub-Flavored Markdown through the immutable prompt policy. Repeat the format contract after untrusted context, prefer semantic Markdown tables/lists/code, and prohibit raw HTML and wrapping the entire answer in one code fence.
- Treat AI chat IDs as authorization-scoped data, not routing proof. List and load only threads matching project-session, authenticated candidate, and active state; include the owned thread ID in message processing; and return not-found for guessed IDs.
- New AI chat means inserting a separate `chat_sessions` document. Never implement it by clearing the latest thread, and never use a singular Mongo `one()` query where multiple active threads are valid.
- Honor the configured `docker.host`. Do not prebuild images on ordinary create/update/upload/file mutations; final save is the explicit preparation boundary and actual terminal/test execution still requires Docker.
- Keep product browser identity in the frontend repository. Do not add a backend favicon route, repurpose tenant-logo storage, or change backend runtime/security configuration to address a browser favicon cache issue.
- A frontend-only static asset cleanup does not authorize backend changes. Verify frontend references/build and backend health, and never copy backend `.env` credentials or encoded/generated certificates into the frontend repository.
- Keep `.env.example` limited to required product variables. Any optional override belongs only in a deployment that differs from the documented `application.properties` default. JWT, encryption, SMTP, embedding, managed data-service, and R2 credentials must not have insecure application defaults.

## 24. Absolute prohibitions

- No secret exposure.
- No unverified cross-user/cross-tenant access.
- No reliance on UI hiding for authorization.
- No unauthenticated terminal, screen, preview, recording, or AI access presented as safe.
- No blocking I/O on event-loop threads.
- No arbitrary client-controlled Docker resources or filesystem paths.
- No destructive broad filesystem/Git commands.
- No port changes as a shortcut for a stale process.
- No claiming green tests, secure WebSockets, isolated networking, or complete
  AI tooling when evidence says otherwise.
- No committing unrelated user work.

## 25. Completion rule

Before handing off, confirm the behavior works, security/ownership boundaries are enforced, reactive/resource rules are respected, frontend contract matches, verification evidence is recorded, anchors are current, and only intended files are staged/committed. If any part is incomplete, state it directly with the exact blocker or risk.

## Last audited

2026-07-31
