# Backend Memory

> **Critical directive:** Read every file in this `anchor.md/` directory at the start of each backend session. Use this file as the handoff summary and the other files as the architecture, design, product, roadmap, and rule contracts. After every completed task, update **Current Progress**, **Next Steps**, **Known Issues**, and **Last Updated**, plus any other affected anchor document.

## Project Context

- **Project**: Mutex backend for the B2B/B2C vibecoding interview platform.
- **Active branch**: `main`.
- **Stack**: Java 21, Spring Boot 3.3.5, WebFlux, reactive MongoDB, reactive Redis, Kafka, WebSockets, and Docker Java SDK.
- **Architecture**: Reactive APIs and repositories, stateless JWT authentication, dynamic isolated execution containers, and a multi-LLM factory.
- **Repository layout**: The Spring Boot Maven project is in `main/`; infrastructure and the primary startup script are at the service root.

## Current Local Development Workflow

- Run the backend from `mutex-backend-service` with `./run.sh`.
- `run.sh` loads backend variables from the root `.env`, requires `MONGODB_URI`, creates the shared `redis_data` volume when needed, and starts or reuses the infrastructure containers.
- The Spring Boot backend is **not** a Compose service. It runs directly on the laptop with `main/mvnw spring-boot:run` and listens on port `8080` by default.
- Docker runs only the shared infrastructure services: `zookeeper`, `kafka`, and `redis`.
- The local backend connects to Redis at `localhost:6379` and Kafka at `localhost:9092`. Kafka containers use the internal broker address `kafka:29092`.
- MongoDB uses the Atlas URI from `.env`; the development Compose stack does not start a MongoDB container.
- Shared infrastructure uses Compose project/network name `shared-infrastructure`. Redis data persists in the external named volume `redis_data`.
- Spring Boot's automatic Compose lifecycle is disabled for this workflow. `main/compose.yaml` points to the root infrastructure definition for consistency, but `run.sh` owns startup.
- Stopping the local backend does not intentionally tear down the shared infrastructure containers; they are reused on the next run.

## Startup and Troubleshooting

```bash
cd /Users/ronit/Startup/Mutex/mutex-backend-service
./run.sh
```

- If port `8080` is occupied, first inspect it with `lsof -nP -iTCP:8080 -sTCP:LISTEN`.
- If it is a stale Mutex Java process, stop that process and rerun `./run.sh`. Do not change `run.sh` or silently select another backend port just to work around a stale process; the frontend expects port `8080`.
- Never kill an unrelated process merely because it owns the port. Identify it before stopping it.
- Do not reintroduce the backend service into `docker-compose.yml` unless the user explicitly requests a return to containerized backend development.
- Never record `.env` values, API keys, database credentials, or JWT secrets in anchor documentation or logs.

## Current Progress

- Reworked local development so Redis, Kafka, and ZooKeeper run in Docker while Spring Boot runs locally.
- Added host-accessible Redis/Kafka ports, dual Kafka listeners, dependency health checks, and persistent Redis storage.
- Made `run.sh` executable and responsible for environment loading, shared infrastructure readiness, and local Maven startup.
- Connected `main/compose.yaml` to the canonical root infrastructure definition and made MongoDB configuration require `MONGODB_URI`.
- Verified the workflow with healthy infrastructure containers and a local Java `MainApplication` listening on port `8080`.
- Refreshed every document under both services' `anchor.md/` directories with current architecture, requirements, rules, roadmap, and startup context.
- Added authenticated display-name updates for learner/recruiter accounts at `PUT /api/auth/me` and tenant-admin accounts at `PUT /api/tenant-admin/me`; admin self-editing continues through the existing admin update API.
- Added trimmed 2–120 character name validation, role-aware reactive repository updates, sanitized responses, and an exact authenticated security rule for `/api/auth/me` before the public auth wildcard.
- Verified Java compilation with `./mvnw -q -DskipTests compile`.

## Next Steps

- Preserve and verify this startup model when changing Compose, environment, or backend boot configuration.
- Complete test execution integration.
- Implement real-time code synchronization.
- Build the analytics dashboard.
- Keep compact profile editing limited to display name until a separately designed email/password verification flow is implemented.

## Known Issues

- A second `./run.sh` invocation fails if an earlier local backend is still listening on port `8080`; stop the stale backend process rather than changing the startup workflow.
- The current Maven test suite does not pass in this local environment: Mockito inline mocking cannot self-attach to the Oracle JDK 21 VM, and `MainApplicationTests` requires a valid MongoDB URI. These are test-environment failures; production compilation succeeds.

## Last Updated

2026-07-19
