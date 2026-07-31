# Mutex Backend: Architecture Overview

Last reviewed: 2026-07-31

Mutex is a real-time, highly concurrent coding assessment platform. The backend is built using **Spring Boot WebFlux** to handle thousands of concurrent WebSocket connections and reactive streams without blocking threads.

## System Components

1.  **Spring Boot WebFlux (Java 21+)**: The core application server handling REST APIs and WebSocket connections.
2.  **MongoDB**: The primary NoSQL database storing users, projects, sessions, chat histories, and durable project embeddings queried through Atlas Vector Search.
3.  **Redis**: Used only for bounded ephemeral data such as OTPs, candidate AI token-usage reservations, and public-contact rate limits.
4.  **Docker Daemon**: The engine that powers per-session terminal workspaces. The backend communicates with it programmatically via the `docker-java` library over UNIX sockets/named pipes. Current bridge-networked containers are a workload boundary, not a production hostile-code-isolation claim.
5.  **Cloudflare R2**: Stores the `.zip` starter-code archives and other durable binary objects.

## Redis/Valkey Data Contract

Aiven Valkey is the application's external Redis-compatible ephemeral store.
The application uses database `0` by default and writes ordinary Redis string
values under these bounded key families:

| Key grammar | Value | Lifetime |
|---|---|---|
| `ai:usage:{projectSessionId}:{optionHash}:input` | Decimal cumulative/reserved AI input-usage counter | Candidate deadline plus one hour; two-day fallback when no deadline exists |
| `ai:usage:{projectSessionId}:{optionHash}:output` | Decimal cumulative/reserved AI output-usage counter | Candidate deadline plus one hour; two-day fallback when no deadline exists |
| `otp:{purpose}:{normalizedEmail}` | Purpose-scoped OTP string | Ten minutes by default; deleted immediately after successful verification |
| `contact:rate:email:{emailHash}` | Public contact submissions for one normalized email | One hour |
| `contact:rate:global` | Process-wide public contact submission count | One hour |

`optionHash` is the first 20 hexadecimal characters of SHA-256 over the stable
LLM-option identity. It avoids putting provider credentials or raw option
configuration in a key. Candidate invitation OTP purposes include invitation
context so a code cannot survive link rotation. Project embeddings are never
stored in Valkey. `emailHash` is the full SHA-256 digest of the normalized
contact email, so the raw address is not placed in the Redis key.

Use cursor-based inspection:

```text
SCAN 0 MATCH "ai:usage:*" COUNT 100
GET "ai:usage:{projectSessionId}:{optionHash}:input"
TTL "ai:usage:{projectSessionId}:{optionHash}:input"
```

The first `SCAN` argument is always the numeric cursor returned by the previous
call; a returned cursor of `0` means the scan is complete. Do not pass a key as
the cursor. Avoid `KEYS *` on production and never use `DEL`, `SET`, `FLUSHDB`,
or `FLUSHALL` for application-owned keys during ordinary inspection.

## MongoDB Project Embedding Contract

Safe project files are split into blocks of at most 2,048 characters. Each
searchable chunk is a document in `project_embeddings` with `projectId`,
`fileName`, `filePath`, `chunkIndex`, `content`, `embeddingModel`, and the
numeric `fileEmbedding` vector. There is no embedding TTL.

The Atlas Vector Search index `project_embedding_vector_index` indexes
`fileEmbedding` with cosine similarity and declares `projectId` and
`embeddingModel` as filter fields. Candidate queries create a query vector and
run `$vectorSearch` with both filters inside the stage. Each of the five
highest-ranked hits is expanded to include up to five preceding and five
following chunks from the same file. The follow-up Mongo query repeats the
project/model scope, clamps the lower chunk index to zero, deduplicates
overlapping windows, and orders the resulting chunks by hit-file priority and
chunk number before they enter the LLM context.

Archive upload, source-file update, source-file deletion, and explicit retry
all serialize a full project rebuild. The job deletes every embedding document
for the project ID before recreating the current archive index. Here, the R2
archive is the recruiter-uploaded source-code ZIP stored at
`projects/{projectId}.zip`; it is the code snapshot used for rebuilds, not an
embedding artifact. An incomplete or failed rebuild removes partial documents
and persists project indexing state as `FAILED`.

## Core Modules

*   **`auth`**: Manages stateless JWT authentication for recruiters, tenant administrators, and invitation-scoped candidates. Candidate OTPs are project-specific, require active recruiter access, and are not generated or delivered after an already-started invitation reaches its fixed deadline.
*   **`project`**: The central domain model. Recruiters create `Project` challenge definitions with starter code, tests, runtime configuration, duration, and LLM options. A candidate start creates a normalized `ProjectSession` attempt that references the project instead of copying its configuration.
*   **`terminal`**: The most complex subsystem. It intercepts `ws://` connections, provisions a candidate-owned Docker container using `DockerTerminalService`, and pipes the raw standard input/output streams between the React frontend (xterm.js) and the shell. Stronger production sandbox and egress controls remain a deployment requirement.
*   **`execution`**: Runs automated test suites inside the candidate's Docker container to evaluate their code.
*   **`ai`**: Provides AI Copilot features. It indexes the candidate's codebase, generates embeddings, and uses an LLM to provide contextual coding assistance.
*   **`admin` / `recruiter`**: Role-based controllers for platform management.

## Candidate Attempt Lifecycle

Candidate work is separated into four persistence concerns:

```text
ProjectAccess
  invitation delivery, OTP verification, accessStartedAt, revocation

ProjectSession
  fixed deadline, active/ended state, timer, terminal completion,
  latest ordinary-submission metrics

TerminalSession
  candidate container identity, published image mapping, runtime status,
  mirrored deadline

ScreenRecording
  candidate-driven upload/finalization metadata and one final R2 object
```

An ordinary test Submit is deliberately not a terminal transition:

```text
ACTIVE
  -- Run --> ACTIVE
  -- Submit --> ACTIVE + replace lastSubmission* metrics
  -- Finish Test --> COMPLETED + submittedAt=server now + stop runtime
  -- deadline browser completion --> SUBMITTED
       + submittedAt=expiresAt + stop runtime
  -- offline scheduler after deadline --> EXPIRED
```

`SUBMITTED` remains the persisted timeout state for compatibility, while the
sanitized recruiter product status maps it to `COMPLETED`. A future-deadline
legacy `SUBMITTED` row created by the former submit-ends-attempt workflow is
normalized to `ACTIVE`; this does not reopen completed or elapsed attempts.

The latest Results metrics on `ProjectSession` are:

```text
lastSubmissionAt
lastSubmissionPassedTests
lastSubmissionTotalTests
lastSubmissionElapsedSeconds
```

They form a bounded latest-result snapshot, not an append-only execution
history. `completedAt` is projected separately from terminal `submittedAt`, so
repeated Submit never ends live terminal, AI, chat, capture, or recruiter
monitoring.

## Candidate Submit Data Flow

```text
Candidate POST /api/candidate/projects/{sessionId}/submit
        |
        v
CandidateRequestScope
  exact tenant/project/access/email from JWT
        |
        v
TestCaseExecutionService
  validates ACTIVE + future deadline + ready project
  uses existing RUNNING TerminalSession/container
  executes tests sequentially
        |
        v
ExecutionResult
        |
        v
ProjectSessionService
  records latest passed/total/timing metrics
  preserves ACTIVE, submittedAt, deadline, container, recording
        |
        v
Recruiter access projection
  Results tab receives latest metrics independently of completion
```

Finish Test is a separate candidate request after the browser has flushed
capture. It stops/removes candidate-session containers and persists
`COMPLETED`. Timeout additionally performs defensive recording finalization and
uses the fixed deadline as completion time.

## Request Lifecycle (Terminal Session)

1.  **Connection**: The React frontend initiates a WebSocket handshake.
2.  **Upgrade**: `WebSocketConfig` routes the request to `TerminalWebSocketHandler`.
3.  **Provisioning**: `DockerTerminalService` consumes the recruiter-prepared READY image and single-flights container lookup/creation per candidate session. Candidate connection never builds or falls back to a generic image.
4.  **Streaming**: Reactive `Sinks` (Pipes) are created. Keystrokes flow from WebSockets to Docker Stdin. Terminal output flows from Docker Stdout to WebSockets.
5.  **Teardown**: WebSocket disconnect, inactivity, Run, and ordinary Submit do
    not destroy the workspace. Explicit Finish Test or exact-deadline cleanup
    stops/removes it; scheduled cleanup remains the offline/restart fallback.

*(For the configuration files that wire this together, see [config.md](config.md).)*

REST and WebSocket CORS share the validated
`CORS_ALLOWED_ORIGIN_PATTERNS` configuration. Production packaging and the
current dedicated-VM runtime are documented in
[deployment_oracle_vm.md](deployment_oracle_vm.md); current security/privacy
controls and remaining risks are recorded in
[security_privacy_audit.md](security_privacy_audit.md).

## Pagination and bounded collections

Growing collection endpoints return `ApiResponse<PageResponse<T>>` and use
zero-based `page`/`size` parameters. `PageSpec` caps pages at 100 records,
allowlists sort fields, escapes search input, and adds `_id` as a stable
tiebreaker. `ReactivePageService` applies count plus Mongo `skip`/`limit`;
controllers must not collect an entire repository result and slice it.

The contract covers platform and tenant directories, projects/candidates,
candidate sessions, recording/chat/AI histories, terminal approvals, and both
file explorers. Recruiter notification polling is a bounded cursor feed
(`after`, maximum 100). Provider model/MCP discovery is bounded configuration
data. Full archive traversal exists only in background indexing and is guarded
by the 5,000-file project archive ceiling.
