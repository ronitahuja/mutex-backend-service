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
- Redis/Valkey and Kafka run on Aiven; no local Redis, Kafka, or ZooKeeper dependency container belongs to the normal workflow.
- Source and export only the trusted ignored shell-compatible `.env`; do not restore a secondary runtime override file or directory.
- MongoDB comes from `MONGODB_URI` in `.env`; do not add a local Mongo container unless explicitly requested.
- Keep `SERVER_PORT=8080` and all Atlas/Aiven endpoint, user, password, protocol, database, mechanism, and encoded CA values in `.env`, not hardcoded launcher exports; `KAFKA_SSL_TRUSTSTORE_LOCATION` is launcher-generated and must not be persisted.
- Require Redis TLS and Kafka `SASL_SSL`; do not disable certificate or hostname verification.
- Keep the Kafka project CA encoded only in ignored `.env` as `KAFKA_CA_CERT_BASE64`; `run.sh` must materialize it into a mode-`600` temporary PEM, validate it, unset the encoded value before Maven, and remove the PEM on exit.
- Reject `localhost`, loopback, or container-only Redis/Kafka endpoints in the launcher.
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
- Do not return decrypted LLM credentials.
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
- Ordinary JSON responses use `ApiResponse<T>` with success, message, and data.
- Return meaningful HTTP statuses; do not encode genuine errors in a successful `200` response.
- Streaming, binary, multipart, WebSocket, and preview routes must clearly document their special format.
- Validate all bodies/query/path/multipart inputs.
- Keep routes/methods/body/response/status synchronized with the sibling frontend.
- Search every frontend consumer before changing a public contract.
- Never add a temporary duplicate route without an explicit compatibility/removal plan.

## 8. Authentication rules

- Protected REST endpoints require verified Bearer JWT authentication.
- Validate signature and expiry before using claims.
- Build authorities only from verified claims.
- Derive account ID/email/role from authenticated context, never request payload.
- Keep `/api/auth/me` exact matcher before public `/api/auth/**`.
- Keep admin, tenant, recruiter, and practice/candidate matchers separate.
- Keep `anyExchange().authenticated()` as the fallback.
- Onboarding tokens authorize onboarding only.
- Passwords are strongly hashed and never returned/logged.
- Do not assume frontend route guards provide security.

## 9. Authorization and ownership rules

- Role permission alone is never enough for user-owned or tenant-owned data.
- Practice access must match `ProjectSession.userId`.
- Recruiter access must match `Project.ownerId`.
- Tenant recruiter management must match `RecruiterUser.tenantId`.
- Candidate access must match active verified `ProjectAccess` for email/project.
- Recording, chat, terminal, AI, file, execution, and preview access must resolve the same authorized project relationship.
- Admin access requires an active admin token; do not accept an `ADMIN` string from input.
- Prefer queries that include ID, owner/tenant, and `active = 1`.
- Add tests for authenticated wrong-owner access; a role-only test is insufficient.

## 10. WebSocket rules

- Do not treat `/ws/** permitAll` as acceptable production behavior.
- Authenticate handshake with a mechanism the handler actually validates.
- Never trust email, role, project ID, or sender identity from socket URL/frame.
- Bind verified identity to the authorized project/session before accepting frames.
- Restrict allowed origins; wildcard origin is debt.
- Validate message type, encoding, and size; rate-limit signalling/input.
- Release mappings, sinks, Docker streams, and peer state on close/error/timeout.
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
- Bound numeric values, dates, timer seconds, token counts, ports, message lengths, archive sizes, recording sizes, and pagination.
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
- Do not mix Docker state into `ProjectSession`; `TerminalSession` owns it.

## 15. File, ZIP, logo, and recording rules

- Resolve all paths under configured storage root and prove they remain there.
- Reject absolute paths, traversal, ZIP slip, symlink escape, unsupported types, control characters, and expansion bombs.
- Enforce request, entry, expanded archive, file, chunk, and total recording limits.
- Perform atomic writes and clean partial files.
- Keep blocking I/O off the event loop.
- Public resource mapping may expose tenant logos only, never archives or recordings.
- Recording view/list/upload must validate project/candidate/recruiter relationship.
- Never return host filesystem paths.
- Preserve current files unrelated to the requested archive mutation.

## 16. Docker and execution rules

- Never accept arbitrary image, container ID, host port, volume, runtime resource limit, or Docker command from a client.
- Apply server-controlled images/templates and port allowlists.
- Always authorize the project/session before container lookup/create/attach/preview.
- Treat current bridge networking and command allowlist as known risks, not secure isolation.
- Apply CPU, memory, time, output, process, disk, and concurrency limits.
- Run workloads non-root with least capabilities and restricted network for production.
- Remove partial/orphan resources on every failure/cancellation.
- Stop/remove operations must be idempotent.
- Scheduled idle cleanup must remain active, safe, and observable.
- Never mount the host Docker socket into execution workloads.
- Hidden tests and expected results must not reach candidate output.

## 17. AI and provider rules

- Provider differences stay behind `LlmApi` adapters.
- Encrypt credentials at rest with required secure configuration.
- Never log or return provider keys, authorization headers, or decrypted settings.
- Validate custom endpoints against SSRF and scheme/host policy.
- Enforce provider timeout, output/token cap, cancellation, and bounded retry.
- Scope chat history/index/context by authorized user and project.
- Treat prompts, code, responses, and MCP output as untrusted.
- Tool calls require explicit schema, allowlist, authorization, and output handling.
- Do not claim unfinished MCP/context behavior works.
- Keep frontend stream/body/settings contracts synchronized.

## 18. OTP, email, and rate-limit rules

- OTPs are purpose/email scoped, expiring, securely generated, and deleted after success.
- Never log OTP values in production.
- Add issuance and verification attempt limits before production.
- Prevent cross-purpose OTP reuse.
- Avoid account enumeration in responses.
- Move SMTP work off the event loop.
- Do not leak mail-provider details to clients.

## 19. Kafka rules

- Do not call a feature Kafka-driven until a real producer and consumer are implemented.
- Before business use, define versioned event schema, key, partitioning, consumer group, idempotency, retry, dead letter, retention, and monitoring.
- Use Aiven `SASL_SSL` with verified CA trust and injected credentials; never use plaintext or disable endpoint identification.
- Let the managed broker enforce replication policy; do not restore hardcoded replication factor `1`.
- Do not introduce duplicate inline and asynchronous side effects without an idempotency plan.
- Remove unused complexity if the product chooses not to use Kafka.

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
- Report known Mockito/JDK/Mongo test-environment failures precisely; do not claim tests passed when they did not.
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

- Update relevant anchors whenever code/runtime/contract/security/status changes.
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
- Keep product browser identity in the frontend repository. Do not add a backend favicon route, repurpose tenant-logo storage, or change backend runtime/security configuration to address a browser favicon cache issue.
- A frontend-only static asset cleanup does not authorize backend changes. Verify frontend references/build and backend health, and never copy backend `.env` credentials or encoded/generated certificates into the frontend repository.

## 24. Absolute prohibitions

- No secret exposure.
- No unverified cross-user/cross-tenant access.
- No reliance on UI hiding for authorization.
- No unauthenticated terminal, screen, preview, recording, or AI access presented as safe.
- No blocking I/O on event-loop threads.
- No arbitrary client-controlled Docker resources or filesystem paths.
- No destructive broad filesystem/Git commands.
- No port changes as a shortcut for a stale process.
- No claiming green tests, implemented Kafka workflows, secure WebSockets, isolated networking, or complete AI tooling when evidence says otherwise.
- No committing unrelated user work.

## 25. Completion rule

Before handing off, confirm the behavior works, security/ownership boundaries are enforced, reactive/resource rules are respected, frontend contract matches, verification evidence is recorded, anchors are current, and only intended files are staged/committed. If any part is incomplete, state it directly with the exact blocker or risk.

## Last audited

2026-07-19
