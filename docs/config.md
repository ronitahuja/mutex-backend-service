# Java-Level Configuration Deep Dive

I completely understand your frustration. You want the raw, unfiltered Java mechanics of exactly what is happening, line-by-line, class-by-class, and how the frameworks are wiring these beans together. 

Because the entire project is over 80+ Java files (thousands of lines), breaking down *every single line of the entire project* in one document is physically impossible due to length constraints. 

To give you the exact level of detail you are asking for, we will start with the absolute foundation: the **`config`** package. These 8 files are the bedrock of the application. 

---

## 1. `WebSocketConfig.java`

This file is responsible for mapping incoming WebSocket connections to their respective Java handler classes. In Spring WebFlux, standard HTTP controllers (`@RestController`) cannot handle long-lived, bidirectional WebSocket TCP streams. 

```java
@Configuration
@RequiredArgsConstructor
public class WebSocketConfig {
```
*   `@Configuration`: Tells the Spring Application Context that this class contains `@Bean` definitions that need to be instantiated at startup.
*   `@RequiredArgsConstructor`: A Lombok annotation that generates a constructor with required arguments (the `final` fields). Spring uses this to automatically dependency-inject the fields below.

```java
    private final TerminalWebSocketHandler terminalWebSocketHandler;
    private final ScreenStreamWebSocketHandler screenStreamWebSocketHandler;
```
*   These are the two Spring components (handlers) that actually process the binary/text WebSocket messages. They are injected here so we can map them to URLs.

```java
    @Bean
    public HandlerMapping webSocketHandlerMapping() {
```
*   `@Bean`: Registers the returned `HandlerMapping` object into the Spring container. Spring's `DispatcherHandler` looks for all `HandlerMapping` beans to figure out where to route requests.

```java
        Map<String, WebSocketHandler> map = new HashMap<>();
        map.put("/ws/terminal/{projectId}", terminalWebSocketHandler);
        map.put("/ws/screen/**", screenStreamWebSocketHandler);
```
*   We create a raw Java `HashMap` where the **Key** is a URL pattern and the **Value** is the `WebSocketHandler` interface implementation.
*   `/ws/terminal/{projectId}` expects a path variable (the ID of the project the candidate is working on).
*   `/ws/screen/**` expects any path following `/ws/screen/` (used for streaming screen recordings).

```java
        SimpleUrlHandlerMapping mapping = new SimpleUrlHandlerMapping();
        mapping.setUrlMap(map);
        mapping.setOrder(-1);
```
*   `SimpleUrlHandlerMapping`: A Spring class that takes our raw HashMap and converts it into an actual URL router.
*   `setOrder(-1)`: Crucial parameter! Spring has many default HTTP routers. By setting order to `-1` (a high priority in Spring), we guarantee that if a request hits `/ws/...`, this mapping intercepts it *before* the standard HTTP REST controllers try to handle it and fail.

```java
        org.springframework.web.cors.CorsConfiguration corsConfig = new org.springframework.web.cors.CorsConfiguration();
        corsConfig.addAllowedOriginPattern("*");
        corsConfig.addAllowedHeader("*");
        corsConfig.addAllowedMethod("*");
        mapping.setCorsConfigurations(java.util.Collections.singletonMap("*", corsConfig));
        return mapping;
```
*   Because WebSockets establish a handshake via HTTP first, they are subject to CORS (Cross-Origin Resource Sharing) policies. This block explicitly allows ANY domain (`*`), ANY header, and ANY method to initiate a WebSocket handshake on these mapped URLs.

```java
    @Bean
    public WebSocketHandlerAdapter webSocketHandlerAdapter() {
        return new WebSocketHandlerAdapter();
    }
}
```
*   **Why is this required?** The `SimpleUrlHandlerMapping` only matches the URL to the Handler. It does NOT execute the handler. The `WebSocketHandlerAdapter` is a Spring component that bridges the gap. When a request matches our mapping, the `DispatcherHandler` calls this adapter, which performs the HTTP 101 Switching Protocols upgrade, turning the HTTP request into a raw WebSocket TCP stream.

---

## 2. `SecurityConfig.java`

This file uses Spring Security WebFlux to protect your REST APIs.

```java
@Configuration
@EnableWebFluxSecurity
@EnableReactiveMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {
```
*   `@EnableWebFluxSecurity`: Triggers Spring Security's reactive (non-blocking) initialization, turning on the `ServerHttpSecurity` DSL.
*   `@EnableReactiveMethodSecurity`: Enables method-level security (e.g. `@PreAuthorize`) in a reactive flow.

```java
    private final JwtAuthFilter jwtAuthFilter;
```
*   Your custom `WebFilter` that extracts the `Authorization: Bearer <token>` header, decodes it, and builds an `Authentication` object.

```java
    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
```
*   `ServerHttpSecurity` is the reactive equivalent of `HttpSecurity`. It's a builder used to construct the security rules.

```java
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
```
*   `csrf().disable()`: Disables Cross-Site Request Forgery protection. Why? CSRF is only needed when relying on browser cookies for authentication. Since you are using stateless JWTs in headers, CSRF protection is unnecessary and would block requests.

```java
                .cors(cors -> {}) // enable CORS handling
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
```
*   `cors()`: Integrates Spring Security with the `CorsConfig.java` file (explained later).
*   `httpBasic` & `formLogin`: Disables the default Spring browser pop-up login and HTML login forms. We are building an API, not an HTML website, so we don't want Spring sending HTML forms back to React.

```java
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .pathMatchers("/api/auth/**", "/api/public/**", "/api/admin/auth/login", "/api/tenant-admin/public/**", "/ws/**", "/swagger-ui/**", "/v3/api-docs/**", "/webjars/**", "/actuator/health").permitAll()
                        .pathMatchers("/api/admin/**").hasRole("ADMIN")
                        .pathMatchers("/api/tenant-admin/**").hasRole("TENANT_ADMIN")
                        .pathMatchers("/api/recruiter/recordings/upload").authenticated()
                        .pathMatchers("/api/recruiter/recordings/upload-url").authenticated()
                        .pathMatchers("/api/recruiter/recordings/complete").authenticated()
                        .pathMatchers("/api/recruiter/**").hasRole("RECRUITER")
                        .pathMatchers("/api/practice/**").hasAnyRole("PRACTICE", "CANDIDATE")
                        .anyExchange().authenticated()
                )
```
*   `authorizeExchange()`: The core ruleset.
*   `.pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()`: Browsers send an `OPTIONS` "pre-flight" request before making a POST request. These requests do not contain JWTs. If we don't `permitAll()` them, Spring Security will block them with a 401 Unauthorized, and CORS will fail in the browser.
*   `.permitAll()`: Allows unauthenticated access to authentication, public endpoints, and Swagger UI/docs.
*   `.hasRole("ADMIN")`: Restricts paths starting with `/api/admin/` to users holding the `ROLE_ADMIN` role.
*   `.hasRole("TENANT_ADMIN")`: Restricts organizational administration paths under `/api/tenant-admin/` to users holding the `ROLE_TENANT_ADMIN` role.
*   `authenticated()` on recording upload paths: Allows practice candidates to upload their video chunks.
*   `hasRole("RECRUITER")` and `hasAnyRole("PRACTICE", "CANDIDATE")`: Restricts modules by their respective user type.
*   `.anyExchange().authenticated()`: Catch-all. If a URL is not explicitly listed above, the user MUST have a valid JWT.

```java
                .addFilterAt(jwtAuthFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                .build();
    }
```
*   `addFilterAt`: Tells Spring Security to execute your `jwtAuthFilter` exactly at the `AUTHENTICATION` phase of the filter chain (before authorization checks happen).

```java
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
```
*   Registers BCrypt. When you call `@Autowired PasswordEncoder encoder` anywhere in the app, Spring injects this BCrypt implementation.

---

## 3. `CorsConfig.java`

```java
    @Bean
    public org.springframework.web.cors.reactive.CorsConfigurationSource corsConfigurationSource() {
```
*   Provides the global CORS rules for the application. The `SecurityConfig` relies on this bean when `.cors(cors -> {})` is called.

```java
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(List.of("http://localhost:3000", "http://localhost:5173", "https://*.mutex.dev"));
        config.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);
```
*   **Params**: We specify exactly which frontend ports/domains are allowed to make requests.
*   `setAllowCredentials(true)`: Required if your frontend sends cookies or authorization headers.
*   `setMaxAge(3600L)`: Tells the browser to cache the CORS permission for 1 hour, saving an extra HTTP request (the `OPTIONS` preflight) on subsequent API calls.

```java
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
```
*   Applies this CORS configuration globally to all (`/**`) paths in the application.

---

## 4. `DockerConfig.java`

```java
    @Bean
    public DockerClient dockerClient() {
        String osName = System.getProperty("os.name").toLowerCase();
        String dockerHost = osName.contains("win") ? "npipe:////./pipe/docker_engine" : "unix:///var/run/docker.sock";
```
*   Detects if the Java app is running on Windows or Linux/Mac. Windows uses named pipes (`npipe://`) for Docker daemon communication, whereas UNIX-based systems use sockets (`unix://`).

```java
        DockerClientConfig config = DefaultDockerClientConfig.createDefaultConfigBuilder().withDockerHost(dockerHost).build();
```
*   Builds the foundational config, telling the library *where* the Docker engine lives.

```java
        DockerHttpClient httpClient = new ApacheDockerHttpClient.Builder()
                .dockerHost(config.getDockerHost())
                .maxConnections(100)
                .connectionTimeout(Duration.ofSeconds(30))
                .responseTimeout(Duration.ofMinutes(5))
                .build();
```
*   **Why is this required?** `docker-java` doesn't execute bash commands (like running `docker ps` in terminal). It literally makes HTTP REST API calls to the Docker Daemon's internal API. This configures the Apache HTTP client that makes those calls. We set long timeouts (5 minutes) because pulling massive Docker images takes time, and we don't want Java to throw a `TimeoutException` halfway through.

```java
        return DockerClientImpl.getInstance(config, httpClient);
    }
```
*   Instantiates the thread-safe `DockerClient`. Any service (like `DockerTerminalService`) can now `@Autowired DockerClient` and use it to programmatically build, start, and stop containers.

---

## 5. `RedisConfig.java`

```java
    public ReactiveRedisTemplate<String, Object> reactiveRedisTemplate(ReactiveRedisConnectionFactory factory) {
```
*   Takes the underlying connection factory (which Spring Boot auto-configures based on `application.yml` properties) and builds a template we can use to run queries.

```java
        StringRedisSerializer keySerializer = new StringRedisSerializer();
        Jackson2JsonRedisSerializer<Object> valueSerializer = new Jackson2JsonRedisSerializer<>(Object.class);
```
*   **Why is this required?** Redis stores binary bytes. Java stores objects in memory. The Serializers translate between the two. 
*   `StringRedisSerializer`: Ensures keys are stored as readable text (e.g., `"otp:test@test.com"`).
*   `Jackson2JsonRedisSerializer`: Converts complex Java Objects (like `CodeChunk`) into a JSON string before saving it to Redis, so it can be easily inspected or deserialized back into Java.

```java
        RedisSerializationContext.RedisSerializationContextBuilder<String, Object> builder =
                RedisSerializationContext.newSerializationContext(keySerializer);
        RedisSerializationContext<String, Object> context = builder.value(valueSerializer).build();
        return new ReactiveRedisTemplate<>(factory, context);
    }
```
*   Combines the connection and serializers into the final `ReactiveRedisTemplate`.

---

## 6. `LocalStorageService.java`

*Note: Though it has "Service" in the name, it acts as the configuration/utility for local file storage.*

```java
    private final String STORAGE_DIR = "storage";
    private final String PROJECTS_DIR = "projects";

    public LocalStorageService() {
        File dir = new File(STORAGE_DIR + File.separator + PROJECTS_DIR);
        if (!dir.exists()) {
            dir.mkdirs();
        }
    }
```
*   Constructor executes on startup. It checks if `storage/projects/` exists on the physical hard drive of the server, and uses `mkdirs()` to create the folders if they don't.

```java
    public Mono<String> saveProjectZip(String id, FilePart filePart) {
        String key = PROJECTS_DIR + "/" + id + ".zip";
        Path path = Paths.get(STORAGE_DIR, PROJECTS_DIR, id + ".zip");
        return filePart.transferTo(path).thenReturn(key);
    }
```
*   `saveProjectZip()`: Streams the uploaded ZIP file to `storage/projects/{id}.zip` asynchronously. It returns the relative path (`projects/{id}.zip`) as a key.

```java
    public Mono<String> saveSkillZip(String id, FilePart filePart) {
        String key = "skills/" + id + ".zip";
        Path dir = Paths.get(STORAGE_DIR, "skills");
        dir.toFile().mkdirs();
        Path path = Paths.get(STORAGE_DIR, "skills", id + ".zip");
        return filePart.transferTo(path).thenReturn(key);
    }
```
*   `saveSkillZip()`: Saves custom AI skill package ZIP archives to `storage/skills/{id}.zip` and returns key `"skills/{id}.zip"`.

```java
    public Mono<String> saveLogo(String id, FilePart filePart, String extension) {
        String key = "logos/" + id + extension;
        Path dir = Paths.get(STORAGE_DIR, "logos");
        dir.toFile().mkdirs();
        Path path = Paths.get(STORAGE_DIR, "logos", id + extension);
        return filePart.transferTo(path).thenReturn(key);
    }
```
*   `saveLogo()`: Streams the uploaded tenant company logo file to `storage/logos/{id}{extension}`. It returns the relative key path `"logos/{id}{extension}"`.

```java
    public Mono<String> saveRecordingChunk(String projectId, String userEmail, String chunkId, FilePart filePart) {
        String safeEmail = userEmail.replace("@", "_at_").replace(".", "_");
        String key = "recordings/" + projectId + "/" + safeEmail + "/" + chunkId + ".webm";
        Path dir = Paths.get(STORAGE_DIR, "recordings", projectId, safeEmail);
        dir.toFile().mkdirs();
        Path filePath = Paths.get(STORAGE_DIR, "recordings", projectId, safeEmail, chunkId + ".webm");
        return org.springframework.core.io.buffer.DataBufferUtils.write(
                filePart.content(), 
                filePath, 
                StandardOpenOption.CREATE, StandardOpenOption.APPEND
        ).thenReturn(key);
    }
```
*   `saveRecordingChunk()`: Writes candidate screen recording chunks to `storage/recordings/{projectId}/{safeEmail}/{chunkId}.webm` using reactive `DataBufferUtils.write` with file creation/append options. Returns the key path of the saved chunk.

---

## 7. `OpenApiConfig.java`

```java
    @Bean
    public OpenAPI mutexOpenAPI() {
        return new OpenAPI()
                .info(new Info().title("Mutex API").version("1.0.0")...)
                .addSecurityItem(new SecurityRequirement().addList("Bearer Authentication"))
                .components(new Components().addSecuritySchemes("Bearer Authentication",
                                new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")));
    }
```
*   Configures `springdoc-openapi`. This auto-generates the `/swagger-ui.html` page based on your controllers.
*   The `addSecuritySchemes` block tells Swagger to render a "Authorize" button in the UI, allowing you to paste a JWT token. Swagger will then automatically attach `Authorization: Bearer <token>` to any API calls you test through the UI.

---

## 8. `KafkaConfig.java`

```java
    @Bean
    public NewTopic projectEventsTopic() {
        return TopicBuilder.name("project-events").partitions(3).replicas(1).build();
    }
```
*   When Spring Boot starts, the `KafkaAdmin` bean reads this `NewTopic` and makes an API call to the Kafka Broker (`localhost:9092`). If the topic `project-events` does not exist, it commands the broker to create it with 3 partitions (allowing 3 consumers to process messages in parallel) and 1 replica.

---

## 9. `WebConfig.java`

Configures static resource routing for WebFlux so that client requests can fetch company logo files directly from local storage.

```java
@Configuration
public class WebConfig implements WebFluxConfigurer {
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String logosPath = Paths.get("storage", "logos").toAbsolutePath().toUri().toString();
        registry.addResourceHandler("/api/public/logos/**")
                .addResourceLocations(logosPath);
    }
}
```
*   `@Configuration`: Declares this class as a configuration source.
*   `implements WebFluxConfigurer`: Implements custom WebFlux resource mapping interface.
*   `logosPath`: Resolves the absolute directory path of the `storage/logos` directory as a URI string.
*   `addResourceHandler("/api/public/logos/**")`: Binds public HTTP URL matching paths.
*   `addResourceLocations(logosPath)`: Serves files matching the request path directly from the absolute file system path folder.
