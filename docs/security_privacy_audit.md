# Security and Privacy Audit

Audit date: 2026-07-31

This is an implementation audit, not a penetration test, compliance
certification, or guarantee of production security. It covers the current
frontend/backend source, public landing claims, role routing, origin handling,
secret boundaries, managed storage, candidate execution, AI context, screen
recording, and deployment packaging.

## Confirmed Controls

- Spring Security uses narrowly public transport routes, role-specific route
  families, and deny-by-default fallback. Services repeat record ownership,
  tenant, project, invitation, candidate-email, active-state, and deadline
  checks where those records are the authority.
- Tenant scope is derived from a trusted browser Origin or same-origin Host,
  resolved through unique `tenant_settings.subdomain`, and compared with the
  JWT plus the current persisted account or invitation. Tenant-owned Mongo
  documents carry the canonical settings `_id`; request-path queries include
  that tenant predicate and child-resource flows verify the parent tenant.
  Request bodies, query parameters, and custom browser headers cannot choose a
  tenant.
- Tenant activity is enforced centrally for tenant admins, recruiters, and
  invitation-scoped candidates. Candidate preflight checks setup and deadline
  state before OTP delivery.
- Every account bearer token is re-bound to the current persisted active
  account. Deactivating a platform admin, tenant admin, or recruiter therefore
  invalidates its still-unexpired token on the next request.
- Public platform/tenant/recruiter login, candidate OTP send/verify, and signed
  onboarding use hashed-subject, expiring, atomic Valkey attempt limits.
  Authentication fails closed if that limit cannot be evaluated.
- Candidate links are opaque tokens whose hash maps server-side to project and
  email. Candidate pages do not collect an email address.
- Project sharing and candidate use require a usable current-model MongoDB
  index and a READY recruiter-prepared runtime. Candidate connection never
  builds a Docker image or chooses an image/tag.
- Candidate test Submit is session/tenant/invitation scoped, executes only in
  the existing owned workspace, and preserves the fixed deadline. It stores a
  bounded latest-result snapshot rather than an unbounded history. Explicit
  Finish Test and timeout are separate terminal mutations; ordinary Submit
  cannot stop the runtime or finalize recording.
- Project LLM credentials and environment values are encrypted before
  persistence and omitted from candidate/general read DTOs. Dotenv, private
  key, credential, and generated runtime files are excluded from the candidate
  file boundary and code index.
- Candidate AI guardrails wrap lower-trust recruiter/project/tool context,
  candidate responses use sanitized Markdown, and recruiter API keys/system
  prompts are absent from candidate model metadata.
- Cloudflare R2 is private. Project archives, tenant logos, skills, and final
  recordings use backend-mediated access. Mongo stores one final recording key,
  not a permanent chunk-key list.
- OTP values and AI usage counters are bounded Valkey data with expiries.
  Durable embeddings remain project-scoped in MongoDB Atlas Vector Search.
- Tenant-originated onboarding, invitation, and OTP mail derives brand/link
  identity from canonical persisted tenant settings. Dynamic content is
  HTML-escaped, subjects are single-line, raster logos are bounded inline
  attachments, and the only remote image fallback is the exact public-logo
  route. The private R2 bucket and credentials are never exposed in mail.
- The public contact endpoint is an exact POST allowlist with bounded
  validation, honeypot filtering, hashed-email and global one-hour Valkey rate
  limits, fixed-subject SMTP delivery, and no application persistence of
  submitted contact content. Its four real fields are visibly marked required
  in the browser and independently mandatory in Java.
- Challenge/project ZIPs, skill ZIPs, logos, recording segments, metadata,
  source edits, AI messages, MCP configuration, paths, token inputs, and
  pagination have explicit count/length/byte bounds. Logo response media type
  is server-derived and returned with `nosniff` plus a restrictive CSP.
- Model-catalog discovery cannot be used as a general server-side request
  proxy: its optional OpenAI endpoint is constrained to the official HTTPS
  model-catalog URL.
- The browser now resolves REST, Fetch, and WebSocket origins through one
  deployment setting. REST and WebSocket CORS use the same explicit trusted
  origin list; blank, path-containing, non-HTTP, and global-wildcard
  configuration is rejected.
- The backend container build uses an allowlist context, a Java 21 runtime, and
  a non-root application user. Application logging defaults to INFO.

## Data Map

| System | Current data | Privacy notes |
|---|---|---|
| MongoDB | platform/tenant/recruiter accounts, tenant settings, challenges, invitation access, candidate sessions including latest passed/total/submission timing, terminal mappings, image mappings, code chunks/vectors, chats, and recording metadata | Durable until the owning workflow deletes it; latest result overwrites the prior snapshot, but no complete product-wide retention schedule is currently enforced |
| Cloudflare R2 | source ZIPs, skills, logos, recording upload parts, and final recordings | Bucket must remain private; failed multipart-style recording parts need operational lifecycle cleanup |
| Valkey | purpose-scoped OTP strings, per-session/per-model AI usage counters, and hashed public-contact rate counters | OTP defaults to ten minutes; AI usage expires at deadline plus one hour or the two-day fallback; contact counters expire after one hour |
| SMTP recipient | tenant-branded onboarding/invitation/OTP mail and platform-branded public website contact messages | Contact content is delivered to the configured recipient and not stored by the application; SMTP-provider processing/retention still applies. Email clients may request the public backend logo endpoint when an inline image cannot be used. |
| Docker host | prepared challenge images and deadline-bound candidate workspaces | Local operational data; Docker socket authority is highly privileged |
| Configured LLM provider | candidate prompt, selected source context, chat history, recruiter system prompt, and tool results required for the request | Subject to that provider's processing and retention terms; credentials and environment values must not be intentionally sent |
| Candidate/recruiter browser | bearer-token session state, reload drafts, notification/read cursors, live screen media | Browser bearer tokens currently use localStorage and inherit XSS risk |

## Fixes Delivered by This Audit

1. Replaced duplicated and hardcoded frontend API origins with one normalized
   HTTP/WebSocket resolver.
2. Replaced fixed REST and overly broad WebSocket origins with one validated,
   deployment-configurable trusted-origin list.
3. Changed product-package logging from DEBUG to INFO by default.
4. Added a complete multi-stage backend image that runs the JVM as a non-root
   user.
5. Reduced the Docker build context to an explicit source allowlist and
   excluded dotenv/swap/target files.
6. Removed an editor swap file from the repository working directory and made
   its ignore rule durable. The recoverable copy remains outside the
   repository until the owner discards it.
7. Rewrote the public landing trust copy to state concrete controls and known
   boundaries instead of certifications or absolute claims.
8. Added an exact, validated, honeypot-protected, Redis-rate-limited public
   contact contract without opening a broad `/api/public/**` matcher.
9. Added canonical tenant IDs and compound tenant query/index contracts across
   accounts, projects, invitations, candidate sessions, embeddings, runtime
   images, terminals, recordings, AI chat, and interview chat. Authentication
   now requires subdomain, JWT, persisted identity/access, and resource scope
   to agree.
10. Added persisted active-account revocation checks to JWT validation and
    repeated active/verified recruiter checks on screen-stream authorization.
11. Added distributed fail-closed attempt limits to all deliberately public
    credential operations.
12. Added bounded DTO, path, MCP environment, upload, and recording-part
    contracts, plus server-owned public-logo media headers.
13. Restricted model-catalog discovery to its official HTTPS destination.

## Open Risks and Required Follow-up

### High priority

- Candidate/recruiter WebSocket authentication places bearer JWTs in query
  strings. Even under TLS, URLs can enter browser, proxy, or infrastructure
  logs. Replace this with a short-lived single-use socket ticket or a
  cookie/subprotocol design and redact query strings everywhere.
- The backend mounts the Docker daemon socket and runs untrusted candidate
  workloads on the bridge network. Docker socket access is effectively
  host-root authority, and bridge networking/resource limits are not a
  production hostile-code sandbox. Use dedicated execution hosts plus stronger
  network egress, seccomp/AppArmor, capabilities, PID/process, filesystem,
  image, and tenant-isolation controls.
- Screen capture is continuous and recordings are durable, but the product
  still needs explicit consent copy, jurisdiction-aware notice, retention
  duration, recruiter/candidate deletion/export workflows, failed-part
  lifecycle cleanup, and an auditable access policy.

### Medium priority

- Ordinary and admin bearer tokens persist in browser localStorage. Harden the
  application CSP and dependency surface now, and evaluate HttpOnly,
  SameSite-secure session cookies or a short-lived access-token design.
- Candidate preflight, chat, AI, WebSocket setup, command approval, upload,
  recording, preview, and execution routes still need workload-specific
  distributed rate and concurrency budgets. Login, OTP, onboarding, and public
  contact now have distributed attempt limits, but bounded inputs alone do not
  prevent authenticated resource exhaustion.
- Repeatable Run/Submit is intentionally available until the deadline, so
  execution requires per-session concurrency/rate controls before hostile
  multi-tenant production use. The current sequential test-case execution
  prevents intra-suite races but does not by itself cap concurrent requests.
- Logout is client-side; there is no refresh-token rotation, account-token
  version, or server denylist for immediate revocation of a stolen JWT.
- Candidate preview and container networking require strict host-port bounds,
  scheme/header filtering, timeout/body limits, and SSRF regression tests.
- Command approval is a workflow guardrail, not a shell sandbox. Parser
  bypasses, aliases, scripts, interpreters, and tool-initiated commands require
  defense in depth.
- Background indexing is in-process. A JVM restart can interrupt a job and
  requires reliable FAILED/stale recovery plus operational observability.
- Provider prompts reduce accidental disclosure but cannot guarantee that an
  LLM follows them. Runtime environment variables remain visible to processes
  inside the candidate container; inject only challenge-scoped secrets with
  minimal authority and rotate them.

## Privacy and Release Checklist

- Publish candidate notice/consent and data-retention language before recording
  real applicants.
- Define deletion SLAs for tenants, projects, invitations, chats, embeddings,
  Docker workspaces/images, and recordings; automate R2 orphan/part cleanup.
- Document every configured LLM provider and subprocess/tool data flow for the
  tenant.
- Rotate any secret ever pasted into chat, logs, Git, screenshots, or shell
  history.
- Keep MongoDB, R2, Valkey, Docker, and port `8080` private; expose only the TLS
  reverse proxy.
- Alert on authentication failures, OTP abuse, indexing/runtime failures,
  recording-finalization failures, container pressure, and unusual AI usage
  without logging tokens, prompts, code, or personal data.
- Run dependency/SCA, secret scanning, SAST, authorization integration tests,
  dynamic testing, and an independent penetration test before production.
- Re-run this audit whenever auth, storage, AI, WebSocket, recording, execution,
  or deployment behavior changes.

## Verification Performed

- Frontend ESLint and production Vite build.
- Desktop and exact phone-width production-preview inspection, footer/anchor
  validation, and horizontal-overflow checks.
- Backend compile and the complete 260-test suite with zero failures, errors,
  or skips.
- A read-only post-migration `mutex_qa` audit confirmed zero tenantless or
  unknown-tenant rows, zero parent/child tenant mismatches, unique populated
  tenant subdomains, tenant-compound account/embedding indexes, and no
  remaining global unique account-email indexes.
- Docker build-context review and ignored-secret checks.
- A real Docker build completed, and image metadata confirms user `mutex`,
  port `8080/tcp`, and the intended Java entrypoint.
- `npm audit` drove patched Axios, form-data, Monaco/DOMPurify, Vite, PostCSS,
  and brace-expansion versions. The only remaining production advisory is for
  React Router's server/RSC action mode. Mutex uses the client-only
  `BrowserRouter` SPA API and no RSC/framework action routes, and
  `react-router-dom` 7.18.1 is the latest registry release at audit time.
  Continue tracking the upstream fix; the scanner still exits non-zero and
  this applicability assessment must not be described as a clean audit.
