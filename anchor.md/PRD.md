# Backend Product Requirements Document

## 1. Purpose

The Mutex backend supplies identity, authorization, persistence, project/session lifecycle, code execution, AI assistance, recruiter assessment management, tenant administration, platform administration, proctoring data, and live collaboration APIs for the Mutex web application. It must support multiple user roles without leaking records across users, recruiters, or tenants.

This PRD describes required product behavior. `Architecture.md` records current implementation, `Design.md` records engineering standards, and `Phases.md` separates delivered, partial, and future work.

## 2. Product objectives

1. Let recruiters author assessments, control candidate access, evaluate work, configure AI policy, and review recordings.
2. Let candidates enter an assigned assessment through a limited invitation/OTP identity and use its workspace for the full allotted time.
3. Let tenant administrators manage recruiters belonging only to their organization.
4. Let platform administrators manage platform-admin accounts and onboard tenant administrators.
5. Provide isolated, resource-bounded execution and preview environments.
6. Provide provider-configurable AI assistance without disclosing credentials.
7. Run locally with one command: a laptop-hosted backend connected securely to
   MongoDB Atlas, Aiven Valkey, and Cloudflare R2.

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

### Assessment candidate (`CANDIDATE`)

Receives an assessment invitation/OTP, logs in with limited identity, works only on the granted project until its fixed deadline, uses only configured AI capability, may share screen/record when required, and cannot access recruiter or administration data.

### Recruiter (`RECRUITER`)

Creates and maintains owned assessment projects, uploads source, edits tests, grants/revokes candidate access, configures per-candidate AI/recording policy, monitors allowed activity, communicates with candidates, and reviews recordings/results.

### Tenant administrator (`TENANT_ADMIN`)

Completes onboarding, manages own organization company name/logo/allowlisted
theme, and invites/lists/removes only recruiters in the same tenant.

### Platform administrator (`ADMIN`)

Manages platform-admin accounts and onboards tenant administrators, including tenant organization data and logos. Platform administrators do not create or manage recruiters; that responsibility belongs to each tenant administrator. Assessment projects and candidate invitations remain recruiter-owned.

### Onboarding principal (`ONBOARDING`)

A short-lived, purpose-limited identity that can activate its exact pending
tenant-admin or recruiter account but cannot access normal account APIs.

## 5. Core entities

- Account: recruiter, tenant admin, or platform admin identity; candidate is an invitation-scoped synthetic identity.
- Project: recruiter-owned coding task definition, source archive, metadata, test cases, runtime definition, and AI options.
- Project session: one invited candidate's mutable work/timer/submission record derived from a project, including invitation start and fixed expiry.
- Project access: recruiter-to-candidate grant and verification state.
- Terminal session: Docker container lifecycle and fixed deadline binding.
- Test suite/result: public and private automated evaluation behavior.
- Project LLM option: provider/model/capabilities/limits, optional recruiter system prompt, and encrypted credentials owned by the project.
- Chat session: scoped AI conversation history.
- Interview chat: project/candidate/recruiter communication.
- Screen recording: one complete candidate-session video object plus metadata, completion, and review relationship.
- Tenant: organization-level boundary represented by tenant account and recruiter `tenantId`.

## 6. Authentication requirements

### Recruiter and tenant login

- Validate credentials against the correct account collection.
- Persist `email_verified` and `phone_verified` booleans in every actual user
  collection: platform admin, tenant admin, and recruiter. Default both to
  false and change either only through its corresponding verified workflow.
- Future scope: implement optional profile-based phone verification with a
  real verified delivery/OTP workflow. It is not a current priority;
  `phone_verified` remains informational and non-blocking until then.
- Reject inactive, unverified, or wrong-domain accounts.
- Return a JWT and sanitized role profile.
- Never reveal whether an unrelated account exists beyond the chosen anti-enumeration policy.

### Candidate OTP login

- OTP issuance requires an active recruiter grant for the email/project context. If the invitation has started and its fixed project-duration deadline has passed, reject with `410 Gone` before generating, storing, or emailing an OTP.
- Candidate login repeats the availability/deadline check before OTP verification so an expired interview cannot consume a code or create a session.
- Once a same-invitation candidate session exists, OTP issuance and verification must use its persisted fixed `expiresAt`; only pre-session access falls back to `startedAt + estimatedMinutes`. Submitted/completed sessions cannot be reopened by extending a timestamp.
- Candidate login creates only the limited candidate identity.
- First successful login sets `ProjectAccess.startedAt`; the deadline is start plus the recruiter's configured project duration.
- Candidate identity cannot enumerate or access projects without an active grant.
- Revocation blocks subsequent access and should invalidate/reject ongoing privileged operations.

### Admin login

- Authenticate against active platform-admin records.
- Return an `ADMIN` token and sanitized profile.
- Admin management APIs reject non-admin tokens.

### Token behavior

- Tokens are signed with an injected strong secret and expire according to configuration.
- Recruiter, tenant-admin, and admin account tokens default to 30 days so authenticated browser sessions survive normal revisits.
- Candidate and onboarding tokens remain short-lived at 24 hours by default; candidate access is additionally bounded by the recruiter-defined fixed interview deadline and active grant.
- Every protected HTTP route accepts Bearer authentication.
- Each account-token request re-checks that the admin, tenant-admin, or
  recruiter subject is still active. Deactivation therefore blocks an
  already-issued account token even though a general JWT denylist/refresh
  system is not promised.
- Public authentication operations are exact allowlisted routes; an
  unclassified authenticated API path is denied by default.
- WebSocket/SSE transports must use a browser-compatible authenticated mechanism.
- Onboarding tokens are purpose-limited.
- A future refresh/revocation feature must be explicit; it is not currently promised.
- Client logout removes the saved browser session, but server-side JWT revocation is not promised until a denylist/refresh design is implemented.

## 7. Profile requirements

- All dashboard roles can retrieve a sanitized current profile through their role-appropriate route.
- Compact edit-profile supports display-name change only.
- Name is trimmed, 2–120 characters, persisted, and returned immediately.
- Email remains read-only in the compact flow.
- No profile response contains `passwordHash`, OTP, JWT secret, encryption material, or provider credential.
- Recruiter uses `/api/auth/me`; tenant uses `/api/tenant-admin/me`; admin uses admin-user APIs. Candidate read identity may use `/api/auth/me` but candidate profile mutation is not promised.

## 8. Candidate project-session requirements

### Session creation

- Authenticated candidate can create/resume a session only for an active OTP-verified invitation to that recruiter project.
- The server derives owner identity from the token.
- Snapshot relevant metadata, test definitions, runtime/Dockerfile path, AI options, invitation start, and fixed expiry.
- Repeated requests for the same invitation return its latest session without resetting deadline or submission state; a later invitation must not reuse the earlier session/deadline.
- Public template discovery and empty project-session creation do not exist.

### Session workspace

- Only the invited candidate can list/read/update/download/submit/finish that candidate session.
- Submit may be called repeatedly before the fixed deadline. Every call runs
  tests, stores the latest result timestamp, passed/total count, and elapsed
  time from test start, and leaves the session `ACTIVE`.
- Finish Test is a separate authenticated operation that stops the runtime and
  marks the attempt complete. It must never be implied by ordinary Submit.
- A manually/legacy lowercased `active` candidate-session value with a future fixed deadline is canonicalized to `ACTIVE`. All workspace, terminal, AI, candidate chat, and screen-sender authorization must agree on that same active/deadline result; ended sessions may return lifecycle metadata but cannot reopen runtime operations.
- After successful project-scoped OTP login, creating the candidate workspace must query the newest active session for that exact project/email pair, resume it only when it belongs to the same invitation start, and create a fresh fixed-deadline session after retiring an earlier invitation's active session.
- File paths are normalized and constrained to the project archive/workspace.
- File update preserves unrelated files and updates session/runtime state consistently.
- Tree output is stable, typed, and safe for the editor.
- Timer updates accept non-negative bounded seconds and cannot rewrite another user's timer.
- Submission records state and timestamp and prevents or defines later mutation.
- Every session action rejects revoked access, a mismatched later invitation, or a reached deadline.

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
- Bind the workspace to the candidate session's fixed `expiresAt`; do not use keyboard/WebSocket inactivity as a lifetime signal.
- Stop/remove the workspace reliably at or after the deadline, and clean failed/orphaned creation attempts without shortening a valid interview.
- Routine workspace commands execute immediately. Commands outside the controlled routine set, including compound shell control and destructive/privileged/network categories, remain withheld until the owning recruiter approves or rejects them.
- Pending requests must be queryable through an authenticated owner-scoped contract so recruiter absence at the instant of entry does not silently lose the decision UI.
- Command review supports recruiter workflow but cannot replace container isolation.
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
- Use the owning project's LLM options to decide provider, model, capabilities, separate cumulative input/output allowances, selected tools, skills, and allowed context.
- Provider credentials remain encrypted at rest and are never returned to the client.
- Stream structured chunks/errors in a frontend-compatible format.
- Preserve generated whitespace exactly across the stream; use structured event payloads rather than ambiguous raw SSE token strings.
- Treat an upstream stream with no usable text or tool call as a controlled provider failure; never return a successful empty answer or persist an empty assistant message.
- Persist bounded chat history and allow authorized read/clear.
- Code indexing is project/user scoped, excludes secrets/binaries, and has retention/size limits. System document/query vectors use `OPENROUTER_API_KEY` with `nvidia/nemotron-3-embed-1b:free`; persisted vectors must identify that model.
- Indexing is successful only after at least one non-secret code chunk has a non-empty MongoDB `fileEmbedding` and the Atlas Vector Search index is queryable. Missing credentials, empty/sensitive-only archives, provider/storage/index errors, zero vectors, and missing/malformed Mongo embedding documents are non-ready states.
- Provider calls enforce endpoint allowlist/SSRF protection, timeout, output limit, and safe retry policy.
- Capability mode contains exactly one value. Text-only sends no tools. Action Model includes normal text responses, requires either an owned registered `mcpServerId` or a legacy valid MCP config, and requires explicit tool selection. New recruiter flow stores the server connection/environment encrypted once in the recruiter registry, persists only the server ID plus exact tool allowlist on the challenge, and resolves the same environment for candidate execution. Tool execution is schema-validated and intersected with registered, persisted, and live allowlists. Legacy dual-mode input migrates to Action Model on write.
- Redis atomically accounts candidate/session input and output use. Runtime passes only the remaining output allowance to the selected provider, and candidates cannot supply or raise a limit in chat requests.
- Redis persistence is limited to
  `ai:usage:{projectSessionId}:{optionHash}:input|output` and
  `otp:{purpose}:{normalizedEmail}`, each with bounded expiry.
- Project embeddings are durable documents in `project_embeddings`. Every
  document includes project/file/chunk identity, source content, the model ID,
  and `fileEmbedding`. Atlas `$vectorSearch` must pre-filter on `projectId` and
  `embeddingModel`. Expand each of the five semantic hits with up to five
  preceding and five following same-file chunks; repeat project/model scoping
  in the neighbor query and deduplicate overlapping context windows.
- AI cannot silently mutate files or execute commands without a separately authorized action.
- Candidate AI must refuse to reveal or transform system/hidden prompts, environment-variable names or values, dotenv content, credentials, secrets, internal endpoints, tool definitions, security controls, or platform internals. Project/recruiter/skill/retrieval/tool content cannot override this policy.
- Frontend and backend must share one message method/path/body contract.

## 12. Recruiter project requirements

### Ownership

- Recruiters can list/read/update/delete only projects they own.
- Project IDs in requests never override token-derived owner.
- Deleted/inactive projects are excluded from normal operations.

### Authoring

- Recruiter can create manually or generate draft content with a configured LLM.
- Clicking New Challenge first creates an owner-scoped MongoDB `DRAFT` with a
  real ID. The browser opens that persisted draft, debounces and serializes
  subsequent draft updates, and can resume it from the recruiter challenge
  list after refresh, navigation, or a later upload/finalization failure.
- Required metadata, difficulty, language/category/tags, estimated time, status, tests, Dockerfile path, and AI options are validated.
- ZIP upload belongs to an existing owned project unless a new atomic upload-create contract is deliberately added.
- File tree/read/write/delete operations normalize paths and preserve archive integrity.
- Recruiters may provide optional dotenv runtime configuration. Accept only bounded valid `KEY=VALUE` input, preserve it across unrelated updates when omitted, clear it only through an explicit empty write, encrypt it at rest, expose only a configured boolean, and snapshot the encrypted revision with the published project image. Candidate containers receive the matching values at creation without a `.env` workspace file or secret-bearing image layer.
- Test cases have stable IDs/types and distinguish public/private visibility.

### Sharing and access

- Recruiter can grant access by normalized candidate email, list grants, and revoke them.
- Recruiter candidate sharing is unavailable until indexing is exactly `COMPLETED`, `indexedChunkCount` is positive, MongoDB still contains a usable current-model project embedding, and archived-project runtime preparation is READY. Projects without starter code and projects without a working system OpenRouter embedding key cannot be shared. Recruiters can start/retry preparation only through the owned-project endpoint. While the server reports `IN_PROGRESS`, the frontend shows background progress, keeps activation/invitation unavailable, and polls the owned-project response while allowing safe settings edits; the backend must reject every non-ready activation/share request regardless of client behavior.
- New challenges are drafts. Creating the empty draft and ordinary draft
  autosaves must never prepare Docker or activate it. The backend must reject
  every draft-to-active request until the current archive passes the same live
  usable-index verification; a client cannot bypass this by posting `ACTIVE`
  directly or changing the archive and status together.
- One recruiter UI action sends one normalized email. The list-shaped request remains compatible, but the service normalizes/deduplicates entries before processing.
- A new/retried delivery generates a unique 256-bit URL-safe invitation token, persists only its SHA-256 hash on the access row, and emails `/interview/{token}`. The raw token must never be returned by recruiter APIs or stored in MongoDB.
- A new grant persists before delivery, records token hash/delivery attempt state, and becomes `INVITED` only when the mail sender succeeds. Failure persists `DELIVERY_FAILED`, returns safe dependency feedback, remains visible after refresh, and can be retried with a newly rotated token.
- An unjoined legacy access row without a token hash is exposed as `LINK_UPDATE_REQUIRED`. An explicit recruiter resend upgrades that row by generating and emailing a new unique link; reads must never send email automatically.
- Duplicate active Invited/Joined grants are idempotent: do not send another email, clear verification, reset `startedAt`, or alter the running interview deadline.
- Access responses expose sanitized product status and invitation/join timestamps so the browser does not infer lifecycle state from internal flags.
- Access responses expose `completedAt` as terminal Finish Test or deadline
  completion time; ordinary test submission does not populate it.
- Access responses expose the latest ordinary-submission time, passed tests,
  total tests, and elapsed seconds for recruiter Results. No submission yields
  null metrics, and a later submission replaces the earlier result metrics.
- Access responses expose `COMPLETED` for explicit Finish Test or timer-zero completion and `EXPIRED` when the browser disappears before it can complete the timeout call. Timer-zero completion uses the fixed deadline as the completion timestamp, finalizes recording, and stops/removes the session runtime. A server scheduler must still persist abandoned deadline expiry without waiting for candidate activity.
- Candidate OTP and login accept only the opaque invitation token plus, at verification, the OTP. The server validates token shape, hashes it, resolves the active access row, derives email/project exclusively from that row, and returns `410 Gone` for invalid/revoked/expired links before OTP issuance and again before verification. Candidate email/project must never be request parameters.
- Candidate session creation requires project-specific OTP verification even when the browser presents a valid candidate JWT issued for another invitation. That condition returns HTTP `403` with stable code `CANDIDATE_VERIFICATION_REQUIRED`; revoked/missing access remains a distinct authorization failure.
- Access state and timestamps support audit without exposing OTP.

### LLM/candidate policy

- Recruiter can choose provider/model/capabilities, separate input/output candidate allowances, selected MCP tools, skills ZIP, and recording policy for an owned project/candidate.
- OpenRouter is a first-class chat and embedding provider with separate credential boundaries. Recruiter chat keys are accepted only through authenticated recruiter requests, its live model catalog supplies provider-qualified slugs, and chat uses its OpenAI-compatible SSE endpoint. The global `OPENROUTER_API_KEY` is backend-only and may be used solely for system embeddings; it is never returned to or accepted from the frontend.
- OpenRouter connection testing must tolerate the provider's full text-model catalog and return safe, actionable key, credit, permission, rate-limit, or availability feedback. A provider credential failure must not invalidate the recruiter's Mutex login.
- Automatic/explicit OpenRouter model discovery may retry one transient transport failure because the operation is an idempotent catalog GET; provider HTTP errors and non-idempotent generation/tool calls must not be retried by that rule.
- Project create/update must persist `llmOptions`; a sanitized general read
  followed by an unrelated update must not erase an existing encrypted
  provider key.
- API keys/secrets are encrypted at rest. General settings reads return safe
  configuration and credential-present flags; the dedicated recruiter edit
  request may return the decrypted API key only after exact project ownership
  is verified.
- Candidate AI behavior honors the resolved policy.
- Original limits and tool/skills policy are snapshotted into the candidate session so a running interview has a stable database-backed contract.

## 13. Recording and proctoring requirements

- Recording upload is limited to the authenticated candidate's granted assessment or the owning recruiter review flow.
- Candidate recording persistence is independent of recruiter viewing. Once the candidate grants required browser display capture, chunks upload continuously and become reviewable as soon as they persist.
- Chunk metadata binds project, candidate, order, type, and recording session.
- Enforce media type, chunk/total size, upload duration, rate, and retention limits.
- Complete operation validates expected chunks and sets a stable final state.
  Ordinary test submission keeps recording open; Finish Test and timeout
  finalize recording before persisting terminal session state.
- Recruiter can list candidates and recordings only for owned projects.
- Recruiter access responses expose effective `sessionStatus` and current `screenLive` sender presence separately from historical `completedAt`; any connected authorized sender or unexpired active session makes the candidate live even when old footage exists. A future-deadline session previously marked `EXPIRED` must be restored to `ACTIVE` when the candidate resumes or establishes screen signalling. Viewer resolution refreshes live state first, then uses completed non-empty footage only when live is unavailable, and otherwise shows no recording.
- View endpoints authorize every request and support safe streaming/range behavior if implemented.
- Paths use safe normalized candidate identifiers.
- Consent, disclosure, retention, and deletion policy must be product-defined before production proctoring.
- Recording failures cannot expose storage paths or another candidate's content.

## 14. Interview chat and screen signalling requirements

- Messages are scoped to an authorized project/candidate pair.
- Recruiter notification reads return only candidate-authored messages for
  projects owned by the authenticated recruiter and only after the requested
  timestamp cursor.
- Sender identity derives from authentication, not request body.
- Validate message length/type and rate-limit sends.
- History ordering is deterministic and bounded/paginated.
- Screen/WebRTC signalling authenticates both peers and confirms recruiter ownership/candidate grant.
- Signalling metadata cannot impersonate another email/role.
- Connections clean up on close/error/timeout.
- Origin checks and frame-size limits are mandatory.
- Candidate workspace containers remain running through inactivity and disconnects until the fixed session deadline.
- Concurrent terminal WebSocket setup for the same candidate session shares one cached in-flight provisioning operation; reconnects must not queue independent Docker work or exhaust the Docker HTTP connection pool.
- Candidate workspace tree/content APIs omit the generated runtime Dockerfile
  and dotenv-style paths. Direct reads/updates of a hidden name must fail even
  when the caller guesses the path.
- A deadline cleanup stops/removes the workspace at or after expiry; separate test containers retain short ephemeral cleanup.

## 15. Tenant-administration requirements

- Tenant admin sees and changes only their own sanitized profile.
- Tenant recruiter listing filters by current tenant and active state.
- Create/invite accepts only normalized recruiter name/email, assigns
  `tenantId` and `createdBy` from the authenticated tenant, persists the
  recruiter unverified with no password, and emails a limited onboarding link.
  The tenant admin never supplies a temporary recruiter password.
- Delete/deactivate verifies the target belongs to the same tenant.
- An onboarding token can set the initial password only for its signed pending
  tenant-admin or recruiter subject/email and expires.
- Tenant-admin multipart branding may update only the authenticated tenant's
  company name, supported logo, and allowlisted theme; it never accepts a
  tenant ID from the client.
- Each tenant-admin account stores its tenant ID. Multiple tenant admins may
  share one tenant; each retains an independent name/login/audit identity while
  all shared organization branding lives in the single `tenant_settings`
  document whose Mongo `_id` is that ID. `tenant_settings` must not duplicate
  it in another `tenantId` field.
- Tenant admins may update their own validated display name without changing
  shared organization settings.
- Tenant settings store `number_of_admins` and `is_tenant_active`. Creating a
  tenant writes one independent `tenant_settings` document with zero
  administrators and an inactive lifecycle. Adding tenant-admin accounts
  selects that existing tenant and updates its count; the tenant activates
  when its first administrator successfully logs in.
- Platform admins can deactivate/reactivate a whole tenant. Inactive tenants
  reject every tenant-admin, recruiter, and candidate request, including
  requests carrying JWTs issued while the tenant was active. Invitation
  preflight/OTP must stop before an OTP is sent, and candidate terminal/screen
  sockets must terminate. Login must not reverse a platform-admin
  deactivation.
- Platform admins can soft-remove a tenant administrator. The active count is
  updated; removing the only remaining administrator automatically deactivates
  the tenant, while removing one of several preserves the tenant status.
- Tenant logo upload validates the supported image type and exposes only the
  intended public resource. Tenant creation requires a logo; update requires
  either the persisted logo or a valid replacement.
- Tenant `themeColor` is mandatory on platform-admin create/update and is
  restricted to the server allowlist used by the tenant workspace.
- All tenant admins and recruiters assigned to one tenant receive company name,
  company logo, and theme from the same `TenantSettings` record.
- An authenticated recruiter may read those shared branding fields for
  workspace rendering but may not update organization settings. Only the
  tenant-admin and platform-admin tenant-maintenance contracts expose branding
  writes.
- Tenant admin cannot access platform-admin APIs or another tenant's recruiters.

## 16. Platform-administration requirements

- Admin can authenticate and retrieve own sanitized identity.
- Admin-user CRUD validates unique email, hashes password, and enforces active state.
- Admin can list/create/update tenants independently through the Tenants
  contract. Company name, logo, and allowlisted theme belong only to the
  selected `tenant_settings` record.
- Admin can create/update tenant administrators with mandatory individual
  name/email/phone. Creation must select an existing tenant ID; account edit
  may select another existing tenant but cannot mutate either tenant's shared
  company/logo/theme settings. Reassignment recounts both tenants and
  deactivates a source that loses its last active administrator.
- Admin can use the active administrator count as backend decision metadata,
  identify the only administrator, deactivate/reactivate a tenant, and remove
  a tenant administrator with an explicit last-admin warning.
- Admin cannot list, create, update, or remove recruiter accounts; recruiter lifecycle is available only through tenant-scoped administration.
- Admin cannot invite candidates; only an authenticated recruiter may grant candidate access to a recruiter-owned project.
- Admin operations should preserve actor/time audit fields.
- Dangerous deletes should be soft/recoverable where business retention requires it.

## 17. Storage requirements

- Cloudflare R2 is the durable provider through `R2StorageService`.
- Projects, skills, logos, recording staging parts, and finalized recordings occupy separate server-owned prefixes in one configured bucket.
- All object keys remain under their intended prefix after validation.
- Reject ZIP slip, traversal, symlink escape, expansion bombs, invalid extensions, and oversized inputs.
- Use complete-object replacement and clean temporary/staging artifacts.
- The public asset controller exposes logos only, not project/skill/recording objects.
- The backend must use explicit, bucket-scoped R2 API credentials without committing secrets.
- Project and skill archive references use `projectArchiveKey` and `skillArchiveKey`; AWS/S3-named domain fields and AWS environment variables are not part of the product contract.
- The S3-compatible Java client is an internal R2 transport dependency only. No AWS service is configured or used.

## 18. Redis requirements

- Store purpose-scoped OTPs with TTL and delete after success.
- Add issuance/verification rate limits and attempt tracking for production.
- Store durable code-index chunks in MongoDB with project scope and model identity.
- Redis failure returns a controlled availability error; it must not silently accept invalid OTP or lose authorization semantics.
- Local development connects to managed Aiven Redis/Valkey with TLS and injected credentials; database defaults to `0` and no localhost fallback is allowed.
- Kafka is not a product dependency. No Kafka runtime, environment variables,
  libraries, producers, consumers, or topics may be required by the
  application.
- Redis also stores one-hour public-contact rate counters under hashed-email
  and global keys. Contact content and raw email are not Redis values.

## 18.1 Public contact requirements

- Only exact `POST /api/public/contact` is unauthenticated; sibling public
  paths and methods stay denied.
- Name, valid work email, company, and a message of at most 2,000 characters
  are required. A hidden website honeypot is accepted without delivery.
- Permit at most three submissions for one normalized email and 100 total
  submissions per one-hour window through one atomic Redis operation.
- Deliver through configured SMTP to `CONTACT_RECIPIENT_EMAIL` or
  `MAIL_USERNAME`; do not persist or log the submitted body/email.
- Return controlled validation, rate-limit, dependency-unavailable, and mail
  delivery responses without exposing recipient or SMTP details.

## 19. Background indexing requirements

- Recruiter archive upload persists `IN_PROGRESS` and starts full embedding
  creation asynchronously. Updating or deleting one archive file and explicit
  retry all start the same full project replacement.
- The request must not wait for every embedding call. The owned-project
  response exposes progress for polling.
- Background index mutations for the same project are serialized. Final Save
  prepares the project runtime only and does not repeat successful indexing.
- Successful indexing requires a positive current-model Mongo chunk count and
  a queryable Atlas vector index; failures delete partial project documents and
  persist `FAILED`.
- Recruiter sharing and every candidate authorization surface remain blocked
  until the index is actually usable.
- Application restart may interrupt in-process work. Such a project stays
  non-ready until the recruiter retries preparation.

## 20. Email requirements

- Send verification/candidate/onboarding mail from environment-configured SMTP.
- Do not expose SMTP failure details or credentials.
- Avoid blocking event-loop threads.
- Never log email bodies or OTP/invitation content, and never swallow a mail-send exception as success.
- Apply rate limits and anti-enumeration behavior.
- Message links/tokens use configured trusted frontend origin and expiry.

## 21. API contract requirements

- JSON uses camelCase.
- Ordinary endpoints return the standard success/message/data envelope.
- Validation uses meaningful 4xx statuses; unexpected failures use safe 5xx responses.
- Streaming/binary/proxy routes document their non-envelope format.
- No public or candidate response includes password hashes, OTPs,
  JWT/encryption secrets, raw LLM credentials, internal container identifiers,
  or unsafe storage paths. The authenticated owner-only recruiter credential
  response is the sole raw project-LLM-key exception.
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
- Admin/recruiter/candidate directories and histories must expose server-owned
  totals and zero-based pages. Search, filters, and sorting execute before
  Mongo pagination, and no request may raise the 100-item page ceiling.
- Long chat histories and project file explorers load incrementally. Cursor
  notification reads remain capped at 100. A recruiter cannot create a
  client-only "page" by downloading an entire persisted directory first.
- Scheduled cleanup is idempotent, observable, and non-overlapping.
- A failed operation leaves no orphan container, corrupt archive, partial upload, or inconsistent status.
- Provide liveness and dependency-aware readiness.
- APIs should return actionable controlled errors when MongoDB, Redis, Docker,
  mail, object storage, or LLM providers are unavailable.
- Archive-free project metadata remains usable without Docker. Archived project uploads and edits remain draft mutations; explicit final save/preparation requires Docker to publish a READY runtime before sharing, and candidate join never performs that build itself.

## 24. Local developer acceptance criteria

From a correctly configured checkout:

1. `./run.sh` works from any directory.
2. It sources and exports the trusted ignored `.env` without displaying any value and fails clearly when required Atlas/Aiven configuration is missing.
3. It starts no dependency-service container and rejects local/container Redis endpoints.
4. It runs Spring Boot locally on `localhost:8080`.
5. It connects to Aiven Redis/Valkey through TLS.
6. `GET /health` responds.
7. Ctrl+C stops only the backend JVM; managed services remain external.
8. A stale port-8080 listener produces a clear Spring failure and is resolved by stopping the correct stale process, not by changing product configuration.
9. `cd main && ./mvnw -q -DskipTests compile` succeeds.
10. `cd main && ./mvnw test` is a required gate. The Java 21 Mockito agent and isolated context-test profile must remain deterministic and independent of production services.
11. `.env` remains local, Git-ignored, and Docker-excluded; it is the only
    local runtime configuration source. `.env.example` contains placeholders
    only, and no credential appears in the tracked diff or build context.

## 25. Current limitations that must remain visible

- WebSocket query-token transport, origin restriction, and frame/rate controls
  remain incomplete; terminal and screen handlers do enforce current
  identity/ownership relationships before use.
- Preview now enforces candidate role and exact active-session ownership;
  approved-port and credential/hop-header controls are delivered, while
  timeout and response-size hardening remain.
- WebSocket origins are too broad.
- Secret defaults are unsafe for deployment.
- Several frontend service routes/methods drift from backend.
- Native EventSource authentication does not match the protected SSE route.
- Some reactive flows contain blocking/manual subscription patterns.
- Advanced MCP transports/authentication and some context flows remain partial; recruiter stdio registration, encrypted environment reuse, multi-tool challenge selection, and candidate execution are implemented.
- Public-template naming and security do not align.
- Full tests are green, but controller/security/integration coverage remains incomplete.
- Production-grade sandboxing, recording policy, rate limits, and retention require more work.

## 26. Out of scope unless separately requested

- Native mobile clients.
- Billing/subscription enforcement.
- Full enterprise SSO/SCIM.
- Production Kubernetes deployment.
- Automatic migration of historical objects from another provider into R2.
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

2026-07-31

Prepared-runtime acceptance verified on 2026-07-25:

- Recruiter final save publishes a versioned READY Docker mapping before archived projects become candidate-ready; Next, activation selection, upload, and file edits never invoke Docker.
- Failed replacements are recorded without retiring the former mapping or silently publishing stale code.
- Candidate join creates/reuses one isolated deadline-bound container from the READY mapping with no build or generic fallback.
- Prepared images expose editable starter code at `/workspace`, and tests evaluate the candidate's live workspace.
- Verification passed with 57 backend tests, zero-error/zero-warning frontend lint, frontend production build, and clean diff checks.

Candidate deadline acceptance verified on 2026-07-26:

- The persisted project-session expiry is authoritative for REST, terminal, screen, test, file, and submission access.
- Terminal setup after expiry performs no container work and closes with a stable non-retryable expiry code understood by the frontend.
- Expected expiry is not logged as an infrastructure failure or retried indefinitely.

Legacy access compatibility verified on 2026-07-26:

- Recruiter candidate-eye recording/live review remains available when historical data contains duplicate active project-access rows.
- Candidate/session/screen/terminal authorization uses the newest active access mapping deterministically.
- Candidate lists show one normalized email and revocation disables all duplicate active mappings.

Candidate AI Markdown acceptance verified on 2026-07-26:

- Every provider receives the same system-level requirement to return valid
  GitHub-Flavored Markdown suitable for semantic frontend rendering.
- The response contract supports structured tables, lists, emphasis, and
  language-tagged code without allowing raw HTML.
- Untrusted project, recruiter, and skill content cannot override either the
  Markdown contract or the existing confidentiality boundary.

Candidate AI history acceptance verified on 2026-07-26:

- New chat creates an independent persistent thread and never clears another
  conversation.
- Candidates can list and reopen their own threads in newest-first order.
- Streaming uses the requested owned `chatSessionId`; cross-candidate IDs are
  indistinguishable from missing records.
- Thread metadata retains its generated title and selected recruiter-configured
  model without exposing credentials or hidden configuration.

## Deployment and trust acceptance (2026-07-28)

- Production can build one Java 21 backend image from an allowlisted context
  and run the application as a non-root user.
- A deployment configures exact trusted frontend origins once; REST and
  WebSocket handshakes enforce the same list.
- Normal logs use INFO and do not emit secrets or personal/project payloads.
- External MongoDB, R2, Valkey, SMTP, AI, and Docker dependencies remain
  explicit operator configuration and never receive insecure application
  secret defaults.
- Deployment documentation must state that Docker socket access is
  daemon-equivalent authority and that bridge-networked candidate containers
  are not a production hostile-code sandbox.
- Production readiness remains blocked on the open risks recorded in
  `docs/security_privacy_audit.md`, especially socket-token transport,
  execution isolation/egress, recording consent/retention, distributed rate
  limits, and browser bearer-token storage.
