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
- Reactive MongoDB, Redis, WebFlux, security, validation, mail, Docker, and OpenAPI dependencies.
- Local laptop-hosted Spring Boot process on port 8080.
- Root `run.sh` that exports trusted shell-compatible `.env`, validates
  external service/TLS requirements without printing values, rejects a local
  Redis endpoint, and runs Maven.
- UTF-8 `.gitignore` that actually ignores local `.env`, plus a tracked placeholder-only `.env.example` configuration contract.
- `.env` excluded from both Git and Docker build contexts so runtime
  credentials remain local-only.
- Aiven Redis/Valkey TLS property mapping.
- Complete Kafka removal: no client dependencies, configuration class,
  application properties, launcher handling, environment variables, producers,
  consumers, or topic contract.
- Verified through the Aiven admin API on 2026-07-28 that the former
  `terminal.output`, `otp.email`, `recording.chunk`, `code.execution`, and
  `execution.result` topics no longer exist.
- Single ignored `.env` contract for all Atlas/Aiven values; the former
  secondary override directory is removed.
- Local dependency-service Compose files and Spring Compose runtime integration removed.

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

- Recruiter and tenant-admin login.
- Candidate OTP issuance/login restricted to active, usable recruiter invitations, with fixed-deadline rejection before OTP issuance/email and before verification.
- Shared responsive HTML/plain-text email presentation for onboarding,
  candidate invitations, OTP, and contact delivery. Tenant-originated mail
  resolves canonical company/logo/allowlisted-theme branding and tenant
  subdomain links; bounded raster logos are inline and the exact public-logo
  API is the non-raster/oversize fallback.
- Per-access opaque invitation URLs with SHA-256 hash-only persistence, token-resolved email/project identity, Start-test OTP delivery, and no candidate-supplied email/project parameters.
- Stable invitation-specific session gate: an identity-valid but project-unverified candidate receives `CANDIDATE_VERIFICATION_REQUIRED`, allowing the frontend to restart this link's OTP flow instead of treating the access failure as an unrecoverable workspace error.
- Admin login.
- JWT generation/validation and WebFlux authentication context.
- Active repository resolution on every admin, tenant-admin, and recruiter
  REST token, so a deactivated account cannot continue using an old JWT.
- Role-specific JWT lifetimes: 30-day recruiter/tenant/admin accounts and 24-hour candidate/onboarding credentials.
- Focused `JwtServiceTest` coverage for account and limited-token lifetimes.
- Exact public authentication allowlisting, explicit role-domain matchers, and
  deny-by-default handling for unclassified routes.
- Exact public website contact POST with DTO validation, honeypot filtering,
  atomic one-hour Redis limits, bounded-elastic SMTP delivery, and no message
  persistence.
- Current profile reads and display-name updates.
- Purpose-scoped Redis OTP keys with expiry/deletion.

Remaining:

- Keep the authoritative product role set limited to admin, tenant admin, recruiter, and candidate.
- Remove unsafe JWT/encryption fallback secrets.
- Add OTP issuance/verification rate limits and attempt lockout.
- Define token refresh and server-side logout revocation policy if required; current logout is client-side token removal.
- Add comprehensive authentication/controller/security tests.
- Standardize anti-enumeration messages.

Production gate:

- No fallback secrets; all login/OTP/profile paths pass wrong-role/wrong-account/inactive tests.

## Phase 2 — Invite-only candidate project sessions

**Status: Partial to delivered for basic workflow**

Delivered:

- Candidate session create/resume/list/detail for verified active invitations.
- File content read/write, tree, download.
- Timer persistence and submission.
- Owner-oriented service queries.
- Normalized candidate attempt state containing project reference, candidate identity, invitation start, fixed expiry, timer, and submission state; project configuration remains in `projects`.
- Public templates, empty learner sessions, and the practice account domain removed.

Remaining:

- Harden archive/path/size handling and error propagation.
- Define post-submission mutation behavior.
- Growing candidate session lists are paginated; retain isolation coverage as
  the remaining work.
- Add controller tests for other-user session isolation.

Gate:

- A candidate cannot read, edit, download, run, time, or submit another candidate's session, a revoked invitation, an earlier invitation's session, or an expired session.

## Phase 3 — Execution container and automated tests

**Status: Partial; blocked for production isolation**

Delivered:

- Docker Java connection and dynamic container lifecycle.
- TTY workspace containers with memory/CPU settings.
- Common preview port mapping.
- Project archive extraction.
- Terminal session persistence with fixed candidate deadline.
- Scheduled one-minute deadline cleanup; inactivity does not stop a valid workspace.
- HTTP/file-exists/command test concepts and structured execution result foundation.
- Public/private test distinction.

Remaining:

- Replace the current validated query-JWT terminal handshake with a production-reviewed transport and restrict origins.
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
- Candidate JWT/session/access/deadline validation before terminal container setup.
- Owner-scoped pending-command list and decision endpoints.
- Recruiter-wide pending-command aggregation for the shared bell.
- Process-memory pending requests plus a compound-command-aware routine-command policy.
- Preview proxy to mapped container ports.
- Candidate-only preview role/session ownership, approved-port enforcement, and
  stripping of Mutex credentials/hop-by-hop headers before container forwarding.
- Frontend integration foundations.
- Cursor-based recruiter-owned candidate-message notification feed.

Remaining:

- Replace WebSocket query-token transport.
- Restrict WebSocket origins.
- Validate frame/event size and rate.
- Persist/audit command decisions if durable history becomes a product requirement.
- Add proxy timeout and request/response size bounds.
- Expand WebSocket origin/frame/rate tests and preview failure-bound tests;
  role/session/port/header authorization has focused coverage.

Production gate:

- Guessed session/project IDs provide no terminal, event, or preview access; origin and stream tests pass.

## Phase 5 — Recruiter project authoring and candidate access

**Status: Partial to delivered for core CRUD**

Delivered:

- Recruiter-owned project create/list/detail/update/delete.
- LLM-assisted project generation foundation.
- Existing-project ZIP upload.
- Encrypted write-only project dotenv configuration with validation, immutable image-mapping snapshot, runtime container injection, and secret omission from recruiter/candidate responses and build contexts.
- Archive tree/file read/write/delete.
- Test update/delete.
- Candidate share, access list, and revoke.
- Post-OTP candidate session creation/resume uses a parameter-safe derived newest-active-session lookup and has focused regression coverage.
- Candidate OTP/login integration.
- Candidate invitation lifecycle hardening: normalized/deduplicated email, immediate persistent access response, delivery `PENDING`/`INVITED`/`DELIVERY_FAILED` state, explicit `LINK_UPDATE_REQUIRED` migration for pre-token links, retry after failure, newest-first access list, sanitized Invited/Joined response, and idempotent duplicate handling that preserves verified/start state.
- Candidate access responses include server-derived terminal `completedAt` and
  the latest ordinary-submission timestamp, passed/total tests, and elapsed
  seconds for the project/candidate pair.
- Focused tests for new delivery, duplicate Joined access, failed-delivery retry/error persistence, and public status mapping.

Remaining:

- Align frontend upload route with backend existing-ID contract.
- Implement or remove frontend archive/share-link expectations.
- Standardize create/upload transaction behavior.
- Strengthen ZIP validation, atomic writes, and resource bounds.
- Add ownership tests for every nested file/test/access route.
- Broaden invitation audit rules; core delivery/join status and access-list
  pagination are implemented.

Gate:

- Recruiter A cannot discover or mutate Recruiter B's project, file, test, grant, or candidate data.

## Phase 6 — AI chat, indexing, and LLM policy

**Status: Partial**

Delivered:

- Provider abstraction/factory for OpenAI, OpenRouter, Claude/Anthropic, and Gemini/Google paths.
- Provider model-fetch endpoint, including OpenRouter's official model catalog and real completion/context limits.
- Bounded large-catalog handling and explicit OpenRouter status translation, including separation of provider-key rejection from Mutex-session authentication.
- One bounded 500 ms retry for transient OpenRouter catalog transport failures, with focused first-failure/second-success coverage.
- Project create/update persistence for provider `llmOptions`, including encryption before persistence and preservation of stored encrypted keys by option ID.
- Focused OpenRouter factory, model-metadata parser, and project-option key-preservation tests.
- Project generation foundation.
- `POST /api/chat/{projectId}/message` SSE.
- Authenticated frontend Fetch streaming is aligned to that POST contract; controller chunks are explicit named SSE events carrying whitespace-safe JSON content and provider frames accept raw or WebClient-decoded forms.
- Chat history read/delete.
- Code-index endpoint and MongoDB `project_embeddings` foundation.
- Usable-index readiness: full project-vector replacement, secret-path exclusion, positive persisted chunk count, Mongo evidence re-check at share time, Atlas vector-index readiness, and `FAILED` state for missing credentials/empty/provider/storage/index failure.
- System embeddings moved from the removed OpenAI environment contract to backend-only `OPENROUTER_API_KEY` with fixed `nvidia/nemotron-3-embed-1b:free`; chunk model-versioning invalidates legacy/mismatched vectors until preparation is retried.
- Candidate prompt confidentiality boundary around untrusted project/recruiter/skill/tool context; hidden prompts, environment data, credentials, and platform internals are prohibited output.
- Encrypted recruiter LLM setting model and read/save routes.
- Separate database-backed input/output candidate allowances, Redis atomic usage reservations, provider usage reconciliation, and provider runtime output caps.
- Documented Aiven Redis/Valkey as OTP/token-accounting storage and MongoDB
  Atlas Vector Search as the durable embedding/retrieval authority.
- Strict exclusive-mode enforcement: exactly one of Text Generation or Action Model persists; legacy dual input normalizes to Action. Text-only sends no tools; Action Model includes text and advertises/executes only selected MCP tools.
- Authenticated MCP discovery plus recruiter/tenant-owned stdio registry CRUD, encrypted connection/environment reuse, multi-tool challenge `mcpServerId` selection, candidate runtime resolution, owned-project skills ZIP upload, centralized MCP lifecycle, and provider-native OpenAI/Claude/Gemini tool-result messages.

Remaining:

- Align remaining LLM-setting routes/methods.
- Enforce project/candidate policy consistently on chat/index.
- Complete remaining large-project/RAG context TODO paths.
- Add provider SSRF controls, timeouts, cancellation, and chat rate limits. Token/output runtime bounds are now implemented.
- Make credential configuration write-only/safely masked.
- Add history/index retention and limits.
- Add live/mock provider HTTP stream and stream-cancellation tests; focused upstream-frame normalization and controller SSE-framing tests now exist.

Production gate:

- No credential/data cross-project leakage; one verified frontend-to-provider streaming path works under timeout/cancellation.

## Phase 7 — Recordings, proctoring, interview chat, and screen relay

**Status: Partial; blocked for production privacy/security**

Delivered:

- Recording metadata/chunk/upload/view/finalization endpoints.
- Candidate-driven continuous chunk persistence independent of recruiter live viewing.
- Candidate list and per-candidate recording list include persisted in-progress and completed recordings.
- Cross-service recruiter review is consolidated under the Candidates-row eye. Access rows report effective session state and actual connected candidate screen-sender presence. Candidate resume/sender authorization also repairs a future-deadline `EXPIRED` row to `ACTIVE`, preventing recording upload and live signalling from disagreeing. The eye refreshes and prioritizes live before metadata, so old footage cannot override the current interview.
- Candidate timer zero calls an idempotent completion endpoint after capture flush; the backend finalizes recording, tears down the candidate runtime, and records completion at the fixed deadline. A 30-second scheduler persists `EXPIRED` only for elapsed attempts whose browser never completes that call.
- Cloudflare R2 recording staging and finalized single-object storage.
- Ordinary Submit orders test execution and latest-result persistence while
  preserving `ACTIVE`; explicit Finish Test or timeout owns recording/runtime
  finalization and terminal session persistence.
- Delivered 2026-07-31: repeatable candidate submissions persist latest
  passed/total and elapsed-time metrics without ending access; future legacy
  `SUBMITTED` rows normalize back to `ACTIVE`.
- Delivered 2026-07-31: `/finish` is the separate idempotent early-completion
  operation, and recruiter access responses provide the Results-tab metrics.
- Candidate upload/complete routes enforce matching JWT identity and active OTP-verified project access.
- Interview chat persistence/read/write foundation.
- Screen/WebRTC signalling relay mapping.

Remaining:

- Replace authenticated screen-socket query tokens with short-lived purpose tickets and restrict trusted origins.
- Bound screen-signalling message types, sizes, and rates; recording HTTP upload/complete identity and signalling peer ownership are enforced.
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
- Tenant-scoped recruiter list/invite/delete. Invite accepts no temporary
  password and activates the pending recruiter through email onboarding.
- Tenant-admin self-service organization company-name/logo/theme update.
- Route plus method enforcement that only `TENANT_ADMIN` may manage recruiters;
  platform `ADMIN` is rejected even through direct API calls.
- Tenant logo/storage foundation through platform admin multipart flows.
- Token-derived tenant ownership in management workflow.

Remaining:

- Add complete cross-tenant isolation tests.
- Add server-side onboarding-token revocation if expiry plus one-time account
  activation is not sufficient for future compliance requirements.
- Harden logo MIME/size/path processing.
- Extend recruiter invitation delivery/recovery audit if required.
- Add broader status/recovery behavior; recruiter-list pagination is delivered.

Gate:

- Tenant A cannot list, create into, update, or delete resources owned by Tenant B.

## Phase 9 — Platform administration

**Status: Delivered baseline**

Delivered:

- Admin authentication and admin-user CRUD.
- Tenant-admin list/create/update with logo multipart data.
- Removed platform-admin recruiter administration; tenant-scoped recruiter management is owned exclusively by tenant admins.
- Removed platform-admin project/template authoring; assessment content and candidate invitations are recruiter-owned.
- Enforced the delegation boundary platform admin → tenant admin → recruiter → invited candidate.
- Added negative route-policy coverage for admin-to-tenant, admin-to-candidate,
  and unclassified-route access.

Remaining:

- Add admin audit trail and actor attribution consistently.
- Define deletion/recovery rules and protect necessary admin accounts.
- Add admin audit coverage; pagination/search/filtering for growing datasets is
  delivered.
- Standardize multipart validation and errors.
- Add admin authorization/controller tests.

Gate:

- All admin mutations require a valid active `ADMIN` token and return sanitized data.

## Phase 10 — Background project indexing

**Status: Delivered**

Delivered:

- Archive upload, explicit retry, file update, and file deletion all start a
  full project embedding replacement on a bounded background scheduler. Final
  Save does not repeat indexing.
- Completion persists a positive chunk count; any failed preparation persists
  `FAILED`.
- Sharing and candidate surfaces verify current-model MongoDB embedding data
  before allowing use.
- Unused message-broker dependency, topics configuration, launcher credentials,
  and test configuration were removed.

Remaining:

- Durable cross-restart job recovery. An interrupted job remains non-ready and
  is recovered through explicit recruiter retry.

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

Delivered test-harness work:

- Java 21 Mockito tests use an explicit test-scoped Byte Buddy agent through Maven Surefire instead of unsupported runtime self-attachment.
- The Spring context smoke test uses a loopback-only `test` profile and does not require valid Atlas/Aiven configuration.
- The complete current backend suite passed on 2026-07-31 with 260 tests,
  0 failures, and 0 errors.

Work items:

- Continue expanding REST security/ownership matrix tests as new APIs are
  introduced.
- Expand the delivered REST wrong-role/default-deny/inactive-account tests into
  a complete endpoint matrix.
- Add WebSocket origin/frame/rate-limit and SSE authentication tests; active
  recruiter screen-receiver and candidate preview ownership checks now have
  focused authorization coverage.
- Add archive traversal/ZIP-bomb and recording-size tests.
- Add Docker resource/orphan/cancellation tests.
- Add LLM secret/SSRF/timeout tests.
- Add rate limits and abuse tests.
- Add readiness, structured correlation, metrics, and alerts.
- Add startup format/strength validation for every required secret in addition to the delivered missing-value validation.

Production gate:

- Compile, full tests, frontend build, contract smoke tests, threat model, and security-critical integration tests all pass in CI-like conditions.

## Current priority order

1. WebSocket and preview authentication/ownership.
2. Secret-strength validation and origin restrictions.
3. Cross-service API contract alignment, especially AI/upload/LLM/SSE.
4. Expand authorization, ownership, and integration test coverage.
5. Docker sandbox and reactive blocking cleanup.
6. Recording/chat privacy and retention controls.
7. Archive/storage limits and atomicity.
8. Role/API consistency.
9. Broader observability and production operations.

## Phase update rule

When work changes a phase:

- move only verified behavior into Delivered;
- keep remaining limitations beside it;
- add the exact validation/test gate;
- update `Architecture.md`, `Memory.md`, `PRD.md`, and any frontend anchors affected;
- do not mark a security-sensitive phase complete from happy-path manual testing alone.

## Last audited

2026-07-31
Delivered cross-service indexing UX:

- Backend initializes projects as `NONE` with zero indexed chunks; archive upload, file update/deletion, and retry each run a full `project_embeddings` replacement, while metadata/final Save preserve the index. It persists `FAILED` and removes partial documents when no usable embedding or vector index remains, and gates sharing on status, positive count, Mongo evidence, and archived-runtime readiness.
- Frontend Project Settings blocks duplicate interaction while upload/edit indexing or final-Save runtime construction is active; candidate `+` never starts preparation.
- Docker configuration honors `docker.host`.
- Archived-project runtime preparation builds only on recruiter final Save, persists immutable mappings in `project_images`, publishes before retiring the old tag, and blocks candidate sharing/join until READY.
- Candidate terminal setup performs no build/fallback, shares one in-flight provisioning operation per project-session, keeps one container alive to the fixed deadline, and runs tests in that live edited workspace.
- Verification gate passed with all 57 backend tests, frontend zero-error/zero-warning lint, production build, and clean diff checks.
- Delivered 2026-07-26: terminal setup shares the candidate-session deadline authority and emits stable non-retryable access/expiry close codes; frontend timer correction and terminal shutdown are coordinated with that contract.
- Delivered 2026-07-26: legacy duplicate `project_access` rows no longer break candidate-eye recording or shared authorization paths; newest-active selection, list deduplication, revoke-all behavior, and deterministic active-recording selection are covered by focused tests.
- Delivered 2026-07-26: the provider-independent candidate prompt policy
  requires GitHub-Flavored Markdown, repeats the format rule after untrusted
  context, and rejects raw HTML/whole-response fences. Focused policy tests and
  the frontend Markdown build/lint gate pass.
- Delivered 2026-07-26: candidate AI conversations are real owner-scoped Mongo
  threads with list/create/detail APIs, per-message thread selection,
  first-prompt titles, selected-model metadata, latest-thread compatibility,
  candidate-only route security, and focused ownership/persistence tests.
- Delivered 2026-07-27: Cloudflare R2 is the sole durable object provider.
  Obsolete AWS/local-S3 environment entries, the unused SES property, local
  storage code, provider-mismatched archive field names, duplicate token-limit
  aliases, unused dependencies, IDE metadata, and stale patch artifacts are
  removed. Required operational secrets no longer have application fallbacks.
- Delivered 2026-07-27: platform tenant create/update now enforces normalized
  mandatory tenant-admin and organization fields, a supported
  persisted-or-replacement logo, and a server-allowlisted `themeColor`.
  Tenant profile reads expose the individual display name and branding
  contract without password hashes, and focused create/update/theme
  validation tests cover it.
- Delivered 2026-07-28: recruiter login/profile and
  `GET /api/recruiter/branding` resolve one authoritative tenant brand by
  persisted `tenantId`. Recruiter access is read-only; organization writes
  remain with tenant admins and platform tenant maintenance, with a focused
  contract regression test.
- Delivered 2026-07-28: tenant admins can update the same authoritative company
  name/logo/theme through tenant-derived `/api/tenant-admin/branding`.
  Recruiter creation now accepts only name/email, emails a limited activation
  link, and stores the recruiter-chosen password only after onboarding.
- Delivered 2026-07-28: normalized organizations into a unique
  `tenant_settings` document whose Mongo `_id` is the canonical tenant ID.
  Tenant-admin and recruiter accounts store that `_id` as their `tenantId`
  reference, all authentication/profile/branding flows resolve the shared
  settings by it, multiple tenant admins can share one organization, and each
  tenant admin can independently edit their display name through
  `/api/tenant-admin/me`.
- Delivered 2026-07-28: repaired records created by the short-lived two-ID
  tenant-settings defect. Legacy references resolve long enough to rewrite
  tenant-admin and recruiter foreign keys to the settings `_id`; new tenant
  settings persist no duplicate tenant ID.
- Delivered 2026-07-28: added tenant lifecycle state and active-admin counts to
  `tenant_settings`. New tenants remain pending through password onboarding and
  activate on the first successful tenant-admin login; platform admins can
  disable/enable the entire tenant or soft-remove one admin, last-admin removal
  disables the tenant, and both login and existing-JWT validation block all
  tenant-admin/recruiter access while inactive.
- Delivered 2026-07-28: tenant deactivation now revokes tenant-admin,
  recruiter, and invitation-scoped candidate traffic centrally on every REST
  request, blocks candidate preflight/OTP before delivery, and closes candidate
  terminal/screen WebSockets with `4008`. Stable `TENANT_INACTIVE` responses
  support one safe contact-administrator logout experience.
- Delivered 2026-07-28: all active user collections now persist canonical
  `email_verified` and `phone_verified` booleans. Both default false, tenant
  admin/recruiter onboarding changes only email verification, and existing
  camel-case email verification remains readable during natural rewrites.
- Deferred future scope: optional phone verification delivery, OTP validation,
  and profile controls. This work is intentionally not prioritized, and
  `phone_verified` must not become an authorization gate before that phase.
- Delivered 2026-07-28: separated organization lifecycle from tenant-admin
  accounts. Platform admins now list/create/edit one `tenant_settings` record
  per tenant, and new tenant-admin accounts must select that existing tenant.
  Account edits cannot change shared company/logo/theme. The tenant selector
  can reassign an administrator to another existing tenant while recounting
  and enforcing both tenant lifecycles; focused lifecycle tests and the full
  backend test suite cover the contract.

## Deployment and security-audit pass (delivered 2026-07-28)

- Centralized and validated credentialed CORS for both REST and WebSocket
  handshakes through one deployment property.
- Added a deployable non-root Java 21 multi-stage backend image and an
  allowlist-only build context that excludes dotenv and editor artifacts.
- Moved service logging to an INFO default and documented Oracle dedicated-VM
  deployment, reverse proxy/TLS, Docker socket group, firewall, health, and
  release requirements.
- Added a concrete security/privacy data map and risk register. This pass does
  not mark production hardening complete: WebSocket query tokens, Docker
  sandbox/egress, screen-recording consent/retention, distributed rate limits,
  preview bounds, browser token storage, and server-side JWT revocation remain.
