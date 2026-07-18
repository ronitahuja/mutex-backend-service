# Architecture

## System Overview
The Mutex backend is a fully reactive microservice built with Spring Boot WebFlux. It connects to MongoDB for persistent storage, Redis for caching and reactive data streaming, Kafka for event streaming, and the Docker Java SDK for dynamic container orchestration. The service communicates with clients via REST APIs and WebSockets.

## Repository and Local Runtime Topology

- The Maven/Spring Boot application lives in `main/`; `main/mvnw` is the canonical build wrapper.
- `run.sh` at the service root is the canonical local-development entry point.
- Spring Boot runs as a local Java process on the laptop at `localhost:8080`; it is intentionally absent from the development Compose services.
- Docker Compose runs only `redis`, `kafka`, and `zookeeper` under the shared project/network name `shared-infrastructure`.
- Redis is published to `localhost:6379`. Kafka is published to `localhost:9092` and uses `kafka:29092` for container-to-container broker traffic.
- MongoDB is external Atlas infrastructure supplied through `MONGODB_URI`; no local MongoDB container is part of the current workflow.
- `docker-compose.yml` at the service root is the canonical infrastructure definition. `main/compose.yaml` includes that file so there is only one service definition to maintain.
- Spring Boot Compose lifecycle management remains disabled. `run.sh` starts or reuses shared containers before executing `main/mvnw spring-boot:run`.
- The shared external volume `redis_data` preserves Redis state across backend restarts.

```text
Frontend (Vite) ───────> localhost:8080 (local Spring Boot process)
                               │
                               ├──> MongoDB Atlas (`MONGODB_URI`)
                               ├──> localhost:6379 (Redis container)
                               ├──> localhost:9092 (Kafka container)
                               └──> local Docker socket (execution containers)

Kafka container ───────> zookeeper:2181
```

## Reactive Architecture
- **Framework**: Spring Boot 3.3.5 WebFlux (fully reactive).
- **Database**: MongoDB (Reactive) via `spring-boot-starter-data-mongodb-reactive`.
- **Cache**: Redis (Reactive) via `spring-boot-starter-data-redis-reactive`.

## Package Structure
```
com.mutex.main          - MainApplication.java (entry point)
com.mutex.config        - SecurityConfig, WebSocketConfig, DockerConfig, KafkaConfig, RedisConfig, CorsConfig, WebConfig, OpenApiConfig, LocalStorageService
com.mutex.common        - GlobalExceptionHandler, ApiException, ApiResponse DTO, EmailUtil, EncryptionUtil, HealthController
com.mutex.auth          - AuthController, AuthService, JwtService, OtpService, JwtAuthFilter
                          Models: PracticeUser, RecruiterUser, TenantUser, UserRole enum
                          DTOs: LoginRequest, LoginResponse, AuthResponse, SignupPracticeRequest, SignupRecruiterRequest, UpdateProfileRequest, UserProfile, PracticeProfileResponse, RecruiterProfileResponse, CandidateProfileResponse
                          Repos: PracticeUserRepository, RecruiterUserRepository, TenantUserRepository
com.mutex.project       - ProjectController, ProjectService, ProjectSessionService, ProjectGeneratorService
                          Models: Project, ProjectFile, ProjectSession, LlmOption
                          DTOs: CreateProjectRequest, FileContentRequest, FileTreeNode, ProjectResponse, LlmOptionPublic
                          Repos: ProjectRepository, ProjectSessionRepository
com.mutex.terminal      - TerminalController, PreviewProxyController
                          Handlers: TerminalWebSocketHandler, ScreenStreamWebSocketHandler
                          Model: TerminalSession
                          Repo: TerminalSessionRepository
                          Service: DockerTerminalService
com.mutex.ai            - AiChatController, AiChatService, CodeIndexingService, LlmModelFetchService
                          LLM: LlmApi (interface), LlmApiFactory, OpenAiApi, ClaudeApi, GeminiApi, LlmMessageChunk
                          MCP: McpClient, McpToolMapper
                          Models: ChatMessage, ChatSession, CodeChunk
                          DTOs: ChatRequest, ChatResponse, IndexRequest
                          Repo: ChatSessionRepository
com.mutex.recruiter     - RecruiterController, ScreenRecordingService
                          Models: ProjectAccess, ScreenRecording, UserLLMSettings
                          DTOs: CreateRecruiterProjectRequest, FetchModelsRequest, LLMSettingsRequest, LlmModelDto, RecordingChunkRequest, ShareProjectRequest
                          Repos: ProjectAccessRepository, ScreenRecordingRepository, UserLLMSettingsRepository
com.mutex.admin         - AdminAuthController, AdminController, AdminUser, AdminUserRepository
com.mutex.tenant        - TenantAdminController
com.mutex.interview     - InterviewChatController, InterviewChat model, InterviewChatRepository
com.mutex.execution     - ExecutionController, TestCaseExecutionService
                          Models: ExecutionResult, Param, TestCase, TestSuite
```

## MongoDB Collection Mappings
- **practice_users**: id, name, email, passwordHash, college, dob, role, emailVerified
- **recruiter_users**: id, name, companyEmail, passwordHash, tenantId, role
- **tenant_users**: id, name, email, companyName, companyLogoKey
- **projects**: id, title/name, description, readme, difficulty, tags, languages, category, dockerFilePath, estimatedMinutes, testCases, status, llmOptions, isPublic, ownerId, order, thumbnailUrl, indexingStatus
- **project_sessions**: id, projectId, userId, startedAt, status, containerId, files, testCases, dockerFilePath, elapsedSeconds, llmOptions
- **terminal_sessions**: id, sessionId, containerId, status
- **video_recordings (ScreenRecording)**: manages video chunks for proctoring
- **ChatSession / ChatMessage**: AI copilot conversation history
- **InterviewChat**: candidate-recruiter live chat
- **AdminUser**: admin credentials
- **ProjectAccess**: userEmail, otpVerified, active, grantedAt, lastAccessedAt
- **UserLLMSettings**: provider, model, capabilities, maxTokens, screenRecordingEnabled

## WebSocket Configuration
- `/ws/terminal/{id}` for terminal PTY streaming.
- `/ws/screen/**` for screen streaming.
- Handler mapping order is set to `-1`.

## Kafka Topics
- `project-events`: Used for event streaming.

## Redis Integration
- Utilizes `ReactiveRedisTemplate` with `Jackson2JsonRedisSerializer`.

## Docker Integration
- Dynamic code-execution container provisioning uses the local Docker daemon through the DockerClient Unix socket.
- Infrastructure containers and dynamic code-execution containers are separate concerns: Compose owns Redis/Kafka/ZooKeeper, while `DockerTerminalService` owns per-session execution containers.
- Local backend development must retain access to the laptop's Docker socket because terminal and test execution features create containers dynamically.

## Security Chain
- WebFlux security chain relies on `JwtAuthFilter` directly feeding into `ReactiveSecurityContextHolder`.
- `/api/auth/me` is explicitly authenticated before the broader public `/api/auth/**` matcher. It supports profile reads and learner/recruiter display-name updates.
- `/api/tenant-admin/me` remains protected by the `TENANT_ADMIN` route matcher and supports tenant profile reads and display-name updates.

## Profile API Contract

- `PUT /api/auth/me` accepts validated `{ "name": string }` for `PRACTICE` and `RECRUITER` JWTs and returns the matching `UserProfile` DTO.
- `PUT /api/tenant-admin/me` accepts the same display-name payload for tenant administrators and returns a sanitized `TenantUser` without `passwordHash`.
- Platform-admin self-editing continues through `PUT /api/admin/auth/users/{id}`.
- Names are trimmed before validation/persistence and must contain 2–120 characters. The compact profile flow does not change login email or password.

## Service Layer Patterns
- Factory pattern utilized (e.g., `LlmApiFactory`).
- Facade pattern implemented (e.g., `DockerTerminalService`).
- DTO pattern with clear separation from models.
- Abstracted service layers.

## External Integrations
- **AWS S3**: Currently stubbed with `LocalStorageService`.
- **OpenAI**: Used for embeddings (`text-embedding-3-small`) and LLM text generation.
- **Other LLMs**: API integrations for Claude and Gemini.
- **MCP Client**: Handles external model context integration.

## Configuration Sources

- Root `.env`: local secrets and external service settings; values must never be copied into documentation.
- `main/src/main/resources/application.properties`: Spring defaults and environment-variable mappings.
- `run.sh`: local-only connection overrides for Redis, Kafka, Redis database `0`, server port `8080`, and disabled Spring Compose lifecycle.
- Root `docker-compose.yml`: health checks, listener configuration, host port publication, network, and persistent Redis volume.

## Last Updated

2026-07-19
