# Mutex Backend: Architecture Overview

Mutex is a real-time, highly concurrent coding assessment platform. The backend is built using **Spring Boot WebFlux** to handle thousands of concurrent WebSocket connections and reactive streams without blocking threads.

## System Components

1.  **Spring Boot WebFlux (Java 21+)**: The core application server handling REST APIs and WebSocket connections.
2.  **MongoDB**: The primary NoSQL database storing users, projects, sessions, and chat histories.
3.  **Redis**: Used for ephemeral data, such as OTPs (One-Time Passwords) for authentication, and caching AI code embeddings.
4.  **Docker Daemon**: The engine that powers the isolated terminal environments. The backend communicates with it programmatically via the `docker-java` library over UNIX sockets/named pipes.
5.  **Local Storage / AWS S3**: Stores the `.zip` files containing the starter code templates created by recruiters.
6.  **Apache Kafka**: Set up for asynchronous event streaming (e.g., decoupling user signup events from email services).

## Core Modules

*   **`auth`**: Manages stateless JWT authentication. Differentiates between `PracticeUser` and `RecruiterUser`. Handles OTP generation and validation.
*   **`project`**: The central domain model. Recruiters create `Project` templates (with starter code `.zip` files). When candidates start a test, the system clones the template into a `ProjectSession`.
*   **`terminal`**: The most complex subsystem. It intercepts `ws://` connections, spins up isolated Docker containers using `DockerTerminalService`, and pipes the raw standard input/output streams between the React frontend (xterm.js) and the bash shell.
*   **`execution`**: Runs automated test suites inside the candidate's Docker container to evaluate their code.
*   **`ai`**: Provides AI Copilot features. It indexes the candidate's codebase, generates embeddings, and uses an LLM to provide contextual coding assistance.
*   **`admin` / `recruiter`**: Role-based controllers for platform management.

## Request Lifecycle (Terminal Session)

1.  **Connection**: The React frontend initiates a WebSocket handshake.
2.  **Upgrade**: `WebSocketConfig` routes the request to `TerminalWebSocketHandler`.
3.  **Provisioning**: `DockerTerminalService` pulls/builds the Docker image, creates a container, and extracts the project `.zip` into the `/workspace` directory.
4.  **Streaming**: Reactive `Sinks` (Pipes) are created. Keystrokes flow from WebSockets to Docker Stdin. Terminal output flows from Docker Stdout to WebSockets.
5.  **Teardown**: When the WebSocket closes or the time limit expires, the container is automatically destroyed.

*(Note: For an exhaustive breakdown of the configuration files that wire this together, see [config.md](file:///c:/Users/Ronit%20Ahuja/Startup/mutex/backend/docs/config.md))*
