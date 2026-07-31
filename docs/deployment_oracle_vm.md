# Oracle Cloud VM Deployment

This deployment shape matches the current Docker-backed Mutex runtime. Use a
dedicated Oracle Cloud Ubuntu VM for the backend and its candidate-container
Docker daemon. Do not colocate unrelated workloads on the same daemon.

## 1. VM and Network

- Use an Ubuntu VM with enough CPU, memory, and disk for concurrent candidate
  containers and prepared challenge images.
- Install Docker Engine and the Compose plugin only if the operator needs it;
  the application itself is a single container and does not require a Compose
  dependency stack.
- Permit inbound `22` only from administrator IPs and `80`/`443` from the
  internet. Do not expose MongoDB, Redis, Docker, or application port `8080`
  through the Oracle NSG/security list.
- Terminate TLS in Caddy, Nginx, or an Oracle load balancer and proxy the API
  and WebSocket upgrades to `127.0.0.1:8080`.
- Use a dedicated API host such as `api.example.com`; build the frontend with
  `VITE_API_BASE_URL=https://api.example.com`.

## 2. Secret File

Store production variables in an operator-owned file outside the repository,
for example `/opt/mutex/backend.env`. Restrict it to the deployment account:

```bash
sudo install -d -m 750 /opt/mutex
sudo install -m 600 /dev/null /opt/mutex/backend.env
```

Populate it from `.env.example` without committing or printing values. For the
standard host layout, set the single public root domain:

```text
ROOT_DOMAIN=mutex-ai.in
```

This derives `https://api.mutex-ai.in`, tenant hosts beneath
`*.mutex-ai.in`, invitation URLs, and the matching credentialed CORS origins.
Use `TENANT_ROOT_DOMAINS`, `TENANT_FRONTEND_BASE_URL_TEMPLATE`,
`CORS_ALLOWED_ORIGIN_PATTERNS`, or `PUBLIC_API_BASE_URL` only when the
deployment deliberately differs from that layout. Do not use a global `*`
with credentialed CORS.

## 3. Build

From the backend service root:

```bash
docker build --pull -t mutex-backend:qa .
```

The multi-stage Dockerfile compiles with Java 21 and provides Java 21, Node 22
with npm/npx, Python 3, and Tini in the runtime image so allowlisted MCP stdio
servers can execute. It copies only the application JAR from the build stage
and runs as UID/GID `10001`. The allowlist `.dockerignore` keeps `.env`, IDE
state, targets, and repository noise out of the build context.

## 4. Run

The backend must reach the same host Docker daemon that owns prepared project
images and candidate containers. On Linux, add the socket group dynamically:

```bash
docker run -d --name mutex-backend \
  --restart unless-stopped \
  --network host \
  --env-file /opt/mutex/backend.env \
  -v /var/run/docker.sock:/var/run/docker.sock \
  --group-add "$(stat -c '%g' /var/run/docker.sock)" \
  mutex-backend:qa
```

Host networking is required by the current preview proxy because candidate
container ports are published on that same host. The OCI network security
group and host firewall must still block public access to `8080` and random
published preview ports; only the reverse proxy should be public.

Mounting `/var/run/docker.sock` gives the backend control equivalent to the
Docker daemon. The non-root application user reduces ordinary container
privilege but does not neutralize socket authority. Treat the VM as a dedicated
execution host, patch it, restrict SSH, and do not use this topology as a claim
of hostile-code isolation.

## 5. Reverse Proxy

The proxy must:

- send ordinary HTTP requests to `127.0.0.1:8080`;
- preserve `Host`, `X-Forwarded-For`, and `X-Forwarded-Proto`;
- support WebSocket upgrade/connection headers for `/ws/**`;
- use production TLS and redirect plain HTTP to HTTPS;
- apply sensible request-body and timeout bounds that still allow project ZIP
  and recording uploads.

## 6. Operations

Verify:

```bash
docker logs --tail 200 mutex-backend
docker inspect --format '{{.State.Health.Status}}' mutex-backend
curl --fail http://127.0.0.1:8080/health
```

If no image-level health check is configured, use the final `curl` from the
host and configure the reverse proxy/load balancer health probe to the same
route.

MongoDB, R2, and Valkey are external managed systems. Candidate recordings and
project archives are not local durable volumes. Docker image layers and active
candidate workspaces are local to this VM; establish capacity alerts, image
cleanup policy, database/R2 backups, and a tested restore procedure before
production use.

## 7. Release Gate

Before deploying:

- run `cd main && ./mvnw test`;
- build the container from the clean allowlisted context;
- verify `java`, `node`, `npx`, `python`, and `python3` inside the built image;
- confirm `CORS_ALLOWED_ORIGIN_PATTERNS` and frontend
  `VITE_API_BASE_URL` match the public hosts;
- verify `.env` is ignored and not in image history;
- test every role, candidate invitation/OTP, WebSockets, archive upload,
  indexing, final Save, candidate container creation, preview, recording, and
  expiry through the TLS host;
- review `security_privacy_audit.md` and accept or remediate its open risks.

### Candidate lifecycle smoke test

For every release that changes project/session/execution behavior, verify one
invitation end to end:

1. Start the candidate session and open its terminal.
2. Run tests through `/api/execution/.../run`; confirm the workspace container
   remains `RUNNING`.
3. Submit tests twice; confirm `ProjectSession.status` remains `ACTIVE` and the
   second result replaces the recruiter `lastSubmission*` projection.
4. Confirm terminal, AI, interview chat, and screen sender remain authorized
   after Submit.
5. Finish Test; confirm every session container becomes `STOPPED`,
   `ProjectSession.status=COMPLETED`, and recruiter `completedAt` is populated
   while latest result metrics remain.
6. In a separate attempt, let the fixed deadline pass and verify timeout
   completion versus scheduled `EXPIRED` fallback.

Do not perform this smoke test with real applicant data. Use a dedicated test
tenant, example candidate identity, disposable workspace, and non-production
recording content.

Last updated: 2026-07-31
