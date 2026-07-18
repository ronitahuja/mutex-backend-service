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

## Error Handling
- Always use `ApiException`; never throw raw exceptions.
- `GlobalExceptionHandler` must catch and process everything, including `WebExchangeBindException` for validation errors.

## Security
- Never expose API keys in responses.
- Use `EncryptionUtil` for sensitive data encryption (AES-256-GCM).
- JWT tokens must be validated via `JwtAuthFilter`.

## Reactive Rules
- **Never block the event loop**.
- Use `Schedulers.boundedElastic()` strictly for blocking I/O tasks.
- All services and controllers must return `Mono` or `Flux`.

## Docker Rules
- Containers must be provisioned with memory (512MB RAM) and CPU (50000 CPU quota) limits.
- Network isolation must be applied (`network=none`).
- 30-minute idle timeout enforcement.

## Code Style
- Use Lombok `@RequiredArgsConstructor` for dependency injection.
- Keep DTOs fully segregated from domain models.
- Utilize constructor injection exclusively (no `@Autowired`).

**THE DIRECTIVE:** "Never introduce new unapproved libraries or hallucinate APIs; maintain strict consistency with the existing design patterns."
