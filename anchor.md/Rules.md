# Development Rules

## Approved Dependencies
- Java 21
- Spring Boot 3.3.5 (spring-boot-starter-webflux, spring-boot-starter-data-mongodb-reactive, spring-boot-starter-data-redis-reactive, spring-boot-starter-websocket, spring-boot-starter-mail)
- Apache Kafka + Reactor Kafka
- Docker Java SDK 3.3.6
- jjwt 0.12.6
- Lombok
- Jackson
- Commons Compress
- SpringDoc OpenAPI 2.5.0

## MongoDB Conventions
- Only reactive repositories are allowed (`ReactiveMongoRepository`).
- Models must use `@Document` annotations.
- Maintain consistent collection naming matching the defined schema.

## API Conventions
- All responses must be wrapped in `ApiResponse { success, message, data }`.
- Use `@Valid` for request validation.
- Trim display names before applying the 2–120 character validation and persist `updatedAt` with the same reactive save.

## Error Handling
- Always use `ApiException`; never throw raw exceptions.
- `GlobalExceptionHandler` must catch and process everything, including `WebExchangeBindException` for validation errors.

## Security
- Never expose API keys in responses.
- Use `EncryptionUtil` for sensitive data encryption (AES-256-GCM).
- JWT tokens must be validated via `JwtAuthFilter`.
- Keep `/api/auth/me` authenticated with an exact matcher ordered before the public `/api/auth/**` matcher.
- Profile update endpoints may change display name only; email and password require a separate verified account-security flow.

## Reactive Rules
- **Never block the event loop**.
- Use `Schedulers.boundedElastic()` strictly for blocking I/O tasks.
- All services and controllers must return `Mono` or `Flux`.

## Docker Rules
- Containers must be provisioned with memory (512MB RAM) and CPU (50000 CPU quota) limits.
- Network isolation must be applied (`network=none`).
- 30-minute idle timeout enforcement.
- The resource/isolation requirements above apply to dynamic user code-execution containers created by `DockerTerminalService`.
- Local dependency infrastructure is defined only in the root `docker-compose.yml` and consists of Redis, Kafka, and ZooKeeper.
- Do not add the Spring Boot backend back to the development Compose stack unless explicitly requested.
- Do not duplicate Compose service definitions in `main/compose.yaml`; it must continue to reference the root definition.
- Preserve the shared infrastructure names, Kafka dual listeners, health checks, and external `redis_data` volume unless a task explicitly changes that contract.

## Local Development Rules

- Start the backend with `./run.sh`; do not use `docker compose up` as the normal backend entry point.
- The backend runs on the laptop at port `8080`; Redis and Kafka are reached at `localhost:6379` and `localhost:9092`.
- Keep `MONGODB_URI` externalized and required. Never commit or document its value.
- Keep Spring Boot's Compose lifecycle disabled when using `run.sh`.
- Shared infrastructure containers may remain running for reuse after the backend exits. Do not tear them down unless requested or required for a diagnosed infrastructure fault.
- If port `8080` is busy, identify the listener first. Stop it only when it is confirmed to be a stale process in scope; do not modify `run.sh` as the default remedy.
- Do not automatically kill unrelated host processes or silently switch ports.

## Session and Verification Rules

- At the beginning of a backend task, read all files in `anchor.md/`, inspect `git status`, and preserve unrelated working-tree changes.
- After a completed task, update `anchor.md/Memory.md` and any affected architecture, design, PRD, phase, or rule document.
- For startup changes, run `bash -n run.sh`, `docker compose config --quiet`, and `git diff --check` at minimum.
- For Java behavior changes, run the narrowest relevant Maven tests; use an end-to-end startup check when connection or boot configuration changes.
- Never expose `.env` contents or secrets in tool output, documentation, tests, or final summaries.

## Code Style
- Use Lombok `@RequiredArgsConstructor` for dependency injection.
- Keep DTOs fully segregated from domain models.
- Utilize constructor injection exclusively (no `@Autowired`).

**THE DIRECTIVE:** "Never introduce new unapproved libraries or hallucinate APIs; maintain strict consistency with the existing design patterns."

## Last Updated

2026-07-19
