# Backend Configuration Reference

Last reviewed: 2026-07-31

## Local Runtime

Run from the service root:

```bash
./run.sh
```

The launcher sources the ignored root `.env`, validates required
external-service configuration without printing values, and runs the Spring
Boot JVM locally.

MongoDB Atlas, Aiven Redis/Valkey, and Cloudflare R2 are external managed
services. Normal startup does not launch dependency containers or the backend
in Compose. The local Docker daemon remains required to prepare
archived-project runtime images and for candidate/test execution containers;
invitation itself never starts a build.

Kafka is not part of the runtime configuration. Do not add `KAFKA_*`
variables, `spring.kafka.*` properties, Kafka client dependencies, or topic
setup.

## Configuration Families

- Server: `SERVER_PORT` (canonical local value 8080).
- MongoDB: `MONGODB_URI`.
- Redis/Valkey: host, port, username, password, TLS, database.
- JWT: `JWT_SECRET`; 30-day account expiry through `JWT_ACCOUNT_EXPIRATION_MS`; separate 24-hour candidate/onboarding expiry through `JWT_CANDIDATE_EXPIRATION_MS` and `JWT_ONBOARDING_EXPIRATION_MS`.
- Mail/OTP/contact: SMTP settings, OTP expiry/length, and optional
  `CONTACT_RECIPIENT_EMAIL`. Website messages default to `MAIL_USERNAME` when
  no separate recipient is configured. `PUBLIC_API_BASE_URL` is the externally
  reachable backend origin used only when an email client needs the public
  fallback for an SVG, oversized, or temporarily unavailable inline tenant
  logo; it defaults to `http://localhost:8080` for local development and must
  be the TLS API origin in production.
- Cloudflare R2: `CLOUDFLARE_R2_ACCOUNT_ID`, `CLOUDFLARE_R2_ACCESS_KEY_ID`, `CLOUDFLARE_R2_SECRET_ACCESS_KEY`, and `CLOUDFLARE_R2_BUCKET`. The standard account endpoint is derived from the account ID.
- Docker: `DOCKER_HOST`/`docker.host` URI (default `unix:///var/run/docker.sock`), memory MB, CPU quota, network intent. `DockerConfig` honors the configured URI. On macOS, Docker Desktop or OrbStack must be running before terminal/test execution; OrbStack provides the default socket symlink while active.
- AI: `OPENROUTER_API_KEY` is the system embedding credential and is mandatory for creating the usable code index required before sharing any challenge. Indexing uses the fixed OpenRouter endpoint and `nvidia/nemotron-3-embed-1b:free` model declared in `application.properties`; embeddings persist in MongoDB `project_embeddings`, and the backend creates/updates `project_embedding_vector_index` with project/model filter fields. No global OpenAI credential or embedding override remains.
- Recruiter AI Settings remain separate from the system indexing credential.
  Recruiters submit project-scoped provider keys through authenticated project
  writes. General reads and every candidate route omit those keys; the
  dedicated recruiter edit endpoint may decrypt one option only after exact
  project ownership verification.
- Deployment domain: required `ROOT_DOMAIN` is the normal single source for the public
  host layout. With `ROOT_DOMAIN=cort-ai.in`, the backend derives tenant
  roots `cort-ai.in,localhost`, invitation URLs beneath
  `https://{subdomain}.cort-ai.in`, production CORS origins
  `https://cort-ai.in` and `https://*.cort-ai.in`, and public API origin
  `https://api.cort-ai.in`. Changing the standard deployment domain therefore
  requires only changing `ROOT_DOMAIN` and restarting the backend.
- CORS: `CORS_ALLOWED_ORIGIN_PATTERNS` is an optional override for a
  non-standard host layout. It is a comma-separated list of explicit trusted
  `http(s)` frontend origins or controlled host wildcards. The same list
  protects REST and WebSocket handshakes. Global `*`, paths, and non-HTTP
  schemes are rejected.
- Tenant domains: `TENANT_ROOT_DOMAINS` and
  `TENANT_FRONTEND_BASE_URL_TEMPLATE` are optional non-standard-layout
  overrides. The root-domain list extracts one DNS-label tenant subdomain;
  the URL template must contain `{subdomain}` and is used for
  tenant-admin/recruiter onboarding and candidate invitation links. Local
  development origins remain allowed by the derived default.
- Logging: optional `MUTEX_LOG_LEVEL`; normal default is `INFO`. Use DEBUG only
  for short, controlled diagnosis and never as a production default.

Secret values belong only in ignored `.env`; `.env.example` contains placeholders. Never copy credentials or CA contents into source, documentation, images, logs, or frontend variables.

The tracked `.env.example` contains only values required for normal product
operation. Optional overrides such as server port, Redis database, model
endpoint/name, SMTP host, and Docker host use the defaults in
`application.properties` and should be added to the ignored `.env` only when
the deployment genuinely differs.

The R2 bucket must remain private. Create an R2 API token with Object Read & Write permission scoped to this bucket. The backend uses list/read/write/delete operations for the `projects/`, `skills/`, `logos/`, and `recordings/` prefixes. Tenant logos are streamed through the narrow public backend route; no R2 object requires public access.

Tenant email branding reads the canonical `tenant_settings` row. Raster logos
up to 1 MB are attached inline from private R2; the configured public API
origin is never an R2 public-bucket URL.

For production, set `CORS_ALLOWED_ORIGIN_PATTERNS` to the controlled tenant
frontend wildcard and any separate platform-admin origin. Do not allow
unrelated wildcard domains. Each `tenant_settings` document needs one unique
lowercase `subdomain`; platform admins manage it through the Tenants editor.

The tracked backend Dockerfile is a multi-stage Java 21 build. Its runtime
contains Java 21, Node 22 with npm/npx, and Python 3 because registered MCP
stdio servers may use any of those allowlisted launchers. Tini forwards
container signals and reaps orphaned MCP subprocesses. The application runs
as non-root UID/GID `10001`; a Linux deployment that mounts the Docker socket
must grant that runtime user the socket's group explicitly.
Because the current preview proxy reaches host-published candidate ports, the
documented VM container uses host networking with firewall protection. See
`deployment_oracle_vm.md`.

## Security Route Map

The current WebFlux policy is:

- Exact `/api/auth/me` and `/api/auth/session`: authenticated, with profile
  method guards.
- Candidate invitation-token OTP/verify and recruiter/tenant login: public transport endpoints with service-level checks. Candidate auth never accepts email/project; token hash resolves both.
- Public tenant onboarding and platform-admin login/bootstrap routes: narrowly allowed.
- `/api/admin/**`: `ADMIN`.
- `/api/tenant-admin/**`: `TENANT_ADMIN`.
- `/api/recruiter/**`: `RECRUITER`, with narrowly ordered recording transport exceptions.
- `/api/candidate/**`: `CANDIDATE`.
- `/api/chat/**`, `/api/execution/**`, and `/api/preview/**`: `CANDIDATE`.
- `/api/terminal/**`: `RECRUITER`.
- `/api/interview/chat/**`: `RECRUITER` or `CANDIDATE`.
- Exact `GET /api/public/logos/{filename}`,
  `GET /api/public/tenant-context`, and the two mapped WebSocket
  handshake shapes are additional public transports; socket handlers perform
  application authorization.
- Exact `POST /api/public/contact` is public, validated, honeypot-protected,
  and atomically rate-limited in Redis. Other `/api/public/**` methods and
  paths remain denied.
- Swagger/OpenAPI routes require `ADMIN`.
- Remaining routes: denied.

Role checks never replace record ownership. Candidate session calls also
validate the exact token `projectAccessId`, project, candidate email, active
OTP-verified invitation start, explicit session status, and deadline.

## Container Lifetime Configuration

Candidate workspace lifetime is not configurable through an idle timeout. The source of truth is:

```text
ProjectAccess.startedAt + recruiter Project.estimatedMinutes
```

The deadline is persisted on both project and terminal sessions. Cleanup scans once per minute. Do not reintroduce `docker.container.idle-timeout-minutes` or activity-based expiry.

Candidate lifecycle actions do not expose a configuration override:

- Run and ordinary Submit preserve the fixed deadline and running container.
- Finish Test may end the attempt early and stops the session runtime.
- Timeout completion is rejected before the fixed deadline.
- The 30-second project-session expiry scheduler and one-minute terminal
  cleanup are independent safety nets; neither extends the allocated time.

`ProjectSession.lastSubmissionElapsedSeconds` is calculated from persisted
server timestamps. It is not controlled by a client timer, environment
variable, or Docker idle setting.

Resource controls remain configurable:

- `docker.container.memory-mb`
- `docker.container.cpu-quota`
- Docker host/socket configuration

## Test-Only Configuration

Run the complete backend suite from `main/`:

```bash
./mvnw test
```

The test runtime is deliberately independent of local `.env` and managed services:

- Maven Surefire loads the test-scoped Byte Buddy agent explicitly, which allows Mockito to run reliably on Java 21 without dynamic agent self-attachment.
- `MainApplicationTests` activates the `test` Spring profile.
- `src/test/resources/application-test.properties` uses loopback-only MongoDB,
  Redis, and mail placeholders for the context smoke test.
- These placeholders create client beans but do not require Atlas, Aiven,
  Redis, Docker, or production credentials to be reachable.
- Test resources must never contain copied endpoints, passwords, API keys, certificates, or other values from `.env`.

## Validation

Before committing configuration changes:

- `bash -n run.sh`
- Verify `.env` remains ignored/untracked and excluded by Docker.
- Validate `.env.example` contains placeholders only.
- Run `cd main && ./mvnw -q -DskipTests compile`.
- Run `cd main && ./mvnw test` when backend source or test infrastructure changes.
- Run relevant focused tests for changed behavior and report any failure exactly.
- Never print resolved secrets while diagnosing.
