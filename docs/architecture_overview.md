# Mutex Backend: Exhaustive Configuration Deep-Dive

I apologize for keeping it too high-level! Let's get under the hood and look at exactly **what** every config does, **why** Spring requires it, and **where/how** it is used in the codebase.

---

## 1. `WebSocketConfig.java`
### What it is
Spring WebFlux does not automatically know how to handle `ws://` (WebSocket) traffic. By default, it only knows how to route standard `http://` traffic (GET, POST). This config file manually registers URLs that should be treated as persistent WebSocket streams rather than standard HTTP requests.

### Why it is required
We need to stream real-time keystrokes from a candidate's browser directly into a Docker container, and stream the container's output back to their screen. Traditional HTTP is stateless and closes after one response, which makes it impossible to stream a live terminal. WebSockets keep the TCP connection permanently open.

### Where and How it is used
*   **The Code**: Inside `WebSocketConfig`, there is a `HandlerMapping` bean. It explicitly maps `/ws/terminal/{projectId}` to the `TerminalWebSocketHandler`.
*   **The Flow**: When the React frontend creates a connection using `new WebSocket("ws://localhost:8080/ws/terminal/123")`, Spring intercepts it. Because of this config, Spring knows not to send it to a standard Controller. Instead, it upgrades the HTTP protocol to the WebSocket protocol and hands the persistent connection directly to the `TerminalWebSocketHandler` (which then links it to the `DockerTerminalService`).

---

## 2. `SecurityConfig.java`
### What it is
This is the absolute core of the backend's security architecture, built using Spring Security's `ServerHttpSecurity` (the WebFlux variant).

### Why it is required
Without this, every single endpoint in your application (`/api/admin`, `/api/project`) would be completely public. Anyone could delete projects or access user data without logging in.

### Where and How it is used
*   **The Code**: It defines a massive `SecurityWebFilterChain` bean.
*   **The Rules**: 
    *   `.pathMatchers("/api/auth/**").permitAll()`: It tells Spring that anyone can hit the login and signup routes.
    *   `.pathMatchers("/api/admin/**").hasRole("ADMIN")`: It tells Spring that anyone hitting these routes MUST have the `ROLE_ADMIN` authority in their JWT.
    *   `.addFilterAt(jwtAuthFilter, ...)`: It inserts your custom `JwtAuthFilter` into the Spring Security pipeline. This filter fires on *every* request, cracks open the `Authorization` header, decodes the JWT, and extracts the user's role and email to populate the `Authentication` object we discussed earlier.

---

## 3. `DockerConfig.java`
### What it is
A configuration that builds a `DockerClient` object (from the `docker-java` library) and injects it into the Spring Application Context as a Singleton Bean.

### Why it is required
Your application needs to programmatically talk to the Docker daemon installed on the server (or your local machine). To do this, it needs to connect to the Docker Engine's UNIX socket (`/var/run/docker.sock`) or Windows pipe.

### Where and How it is used
*   **The Code**: It detects the Operating System (`os.name`). If Windows, it connects via `npipe:////./pipe/docker_engine`. If Linux/Mac, via `unix:///var/run/docker.sock`. It configures timeouts (e.g., waiting a maximum of 5 minutes for a Docker image to download).
*   **The Usage**: The `DockerTerminalService` injects this `DockerClient`. When a candidate clicks "Start Project", the service uses this exact client to run the equivalent of `docker run -d -it ubuntu` to spin up their isolated sandbox environment.

---

## 4. `RedisConfig.java`
### What it is
Configures the `ReactiveRedisTemplate`, which is Spring's way of talking to a Redis server asynchronously.

### Why it is required
Redis stores data in memory as bytes. If you just sent a Java object (like an `OtpRecord` or a `CodeChunk`) to Redis, it would serialize it into unreadable Java byte-code. This configuration tells Redis *how* to translate your Java objects.

### Where and How it is used
*   **The Code**: It sets the key serializer to `StringRedisSerializer` (so keys look like normal strings: `"otp:user@email.com"`) and the value serializer to `Jackson2JsonRedisSerializer` (so Java objects are stored as readable JSON strings).
*   **The Usage**: `OtpService` uses it to save OTPs with a 5-minute expiration. `CodeIndexingService` uses it to cache AI code embeddings so the AI doesn't have to re-read the codebase on every prompt.

---

## 5. `KafkaConfig.java`
### What it is
Configures topics and serializers for Apache Kafka (an event-streaming platform).

### Why it is required
Currently, this is **infrastructure preparation**. In massive systems, when a user signs up, you don't want the Auth Service to directly call the Email Service (if it crashes, the whole signup fails). Instead, Auth drops a message in a Kafka topic ("User Signed Up"), and the Email Service reads it asynchronously.

### Where and How it is used
*   **The Code**: It defines `NewTopic` beans, telling the Kafka broker to automatically create these message queues on startup. Currently, there are no actively running consumers, but it is wired to `localhost:9092` waiting to be utilized.

---

## 6. `CorsConfig.java`
### What it is
Configures Cross-Origin Resource Sharing.

### Why it is required
Modern web browsers (Chrome, Firefox) implement the Same-Origin Policy. If your React app is running on `http://localhost:3000` and it tries to send an AJAX request to your Spring Boot app on `http://localhost:8080`, the browser will immediately block it and throw a CORS error. 

### Where and How it is used
*   **The Code**: It adds a `CorsWebFilter` to the global WebFlux pipeline. When the React app sends a pre-flight `OPTIONS` request to ask permission, this config intercepts it and responds with HTTP headers like `Access-Control-Allow-Origin: *`, telling the browser it is safe to proceed.
