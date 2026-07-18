# Backend Design Standards

## REST API Naming Conventions
- Pattern: `/api/{domain}/{resource}`
- Use `kebab-case` for multi-word paths.

## JSON Payload Standards
- All responses must be wrapped in an `ApiResponse<T>` object:
  ```json
  {
    "success": boolean,
    "message": string,
    "data": T | null
  }
  ```
- Use `camelCase` for all field naming.

## HTTP Methods
- `GET`: For reading/fetching data.
- `POST`: For creating resources or executing actions.
- `PUT`: For full updates.
- `DELETE`: For resource removal.

## Authentication
- Endpoints expecting authorization must look for the header:
  `Authorization: Bearer <token>`

## Error Response Format
- Errors should adhere to the global structure:
  ```json
  {
    "success": false,
    "message": "error description",
    "data": null
  }
  ```

## Validation
- Apply `@Valid` on request bodies in controllers.
- Use field-level constraints (e.g., `@NotBlank`, `@NotNull`, `@Email`) in DTOs.

## Profile Update Contract

- Dashboard profile editing is a display-name-only operation. Accept `{ "name": string }`, trim before validation, require 2–120 characters, and return the updated sanitized profile in `ApiResponse`.
- `PUT /api/auth/me` must remain authenticated even though signup/login routes under `/api/auth/**` are public; keep its exact security matcher before the wildcard matcher.
- Only `PRACTICE` and `RECRUITER` roles use the shared auth profile-update service. Tenant admins use `/api/tenant-admin/me`; admins use the existing admin-user update endpoint.
- Never expose `passwordHash`, and do not couple email/password changes to this lightweight endpoint.

## DTO Naming
- Input payloads: `*Request` (e.g., `LoginRequest`)
- Output payloads: `*Response` (e.g., `LoginResponse`)

## WebSocket Message Format
- **Terminal PTY**: Raw binary.
- **Screen Streaming Metadata**: JSON.

## API Documentation
- Handled by SpringDoc OpenAPI.
- UI available at `/swagger-ui.html`.

## Local API Contract

- The standard local backend origin is `http://localhost:8080`.
- Preserve port `8080` unless a task explicitly coordinates matching frontend configuration changes.
- REST, SSE, preview proxy, and WebSocket changes must be checked against the sibling `mutex-web-service` consumers.

## Runtime Configuration Design

- Configuration belongs in environment variables mapped by `application.properties`; never hardcode credentials or copy `.env` values into source or anchor documentation.
- `MONGODB_URI` is required and points to MongoDB Atlas in the current local workflow.
- The local backend uses `REDIS_HOST=localhost`, `REDIS_PORT=6379`, `REDIS_DATABASE=0`, and `KAFKA_BOOTSTRAP_SERVERS=localhost:9092` as established by `run.sh`.
- Container-only hostnames such as `redis` and `kafka` must not be passed to the laptop-hosted Spring process.
- Spring's automatic Docker Compose lifecycle stays disabled because infrastructure ownership belongs to the root `run.sh` workflow.

## Local Startup Behavior

- `./run.sh` must remain safe to execute from any working directory by resolving paths relative to itself.
- It should start or reuse healthy shared dependency containers, then replace itself with the Maven/Spring process so terminal signals reach the backend.
- Shared infrastructure remains available after the backend exits and is reused by later runs.
- Port conflicts are operational state: inspect the listener and stop only an identified stale Mutex process. Do not rewrite startup configuration merely to bypass a conflict.

## Last Updated

2026-07-19
