# Architecture

## System Overview
The Mutex backend is a fully reactive microservice built with Spring Boot WebFlux. It connects to MongoDB for persistent storage, Redis for caching and reactive data streaming, Kafka for event streaming, and the Docker Java SDK for dynamic container orchestration. The service communicates with clients via REST APIs and WebSockets.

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
                          DTOs: LoginRequest, LoginResponse, AuthResponse, SignupPracticeRequest, SignupRecruiterRequest, UserProfile, PracticeProfileResponse, RecruiterProfileResponse, CandidateProfileResponse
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
- Dynamic container provisioning via DockerClient Unix socket.

## Security Chain
- WebFlux security chain relies on `JwtAuthFilter` directly feeding into `ReactiveSecurityContextHolder`.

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
