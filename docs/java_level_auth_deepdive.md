# Java-Level Module Deep Dive: `auth`

This is the exact, line-by-line, Java-level explanation of the **Authentication** module. This module is responsible for user registration, login, JWT token generation, and OTP email validation.

---

## 1. `JwtAuthFilter.java` (The Gatekeeper)

Every single HTTP request sent to your backend passes through this class before it reaches any Controller. Its job is to intercept the request, crack open the `Authorization` header, and extract the JSON Web Token (JWT).

```java
@Component
@RequiredArgsConstructor
public class JwtAuthFilter implements WebFilter {
```
*   `@Component`: Tells Spring to automatically create a Singleton instance of this class.
*   `implements WebFilter`: This interface is Spring WebFlux's reactive version of the standard `Filter`. It requires you to implement the `filter()` method.

```java
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String authHeader = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
```
*   `ServerWebExchange`: The reactive wrapper that contains both the incoming `HttpRequest` and outgoing `HttpResponse`.
*   We use it to pull out the HTTP Header exactly named `Authorization`.

```java
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return chain.filter(exchange);
        }
```
*   **Why is this required?** If the user doesn't provide a token (e.g., they are trying to access a public route like `/api/auth/login`), or if the token doesn't start with the standard `Bearer ` prefix, we simply ignore it and let the request continue down the chain (`chain.filter(exchange)`). If the route requires authentication, Spring Security will block it later.

```java
        String token = authHeader.substring(7);
        if (!jwtService.isValid(token)) {
            return chain.filter(exchange);
        }
```
*   `substring(7)`: Strips away the characters `"Bearer "` to isolate the raw JWT string.
*   We pass the raw string to `jwtService.isValid()`. If it has expired or was cryptographically forged, we drop the authentication and let the chain continue (which will ultimately result in a 401 Unauthorized if the route was protected).

```java
        try {
            Claims claims = jwtService.parseToken(token);
            String role = (String) claims.get("role");
            UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                    claims.getSubject(), null, List.of(new SimpleGrantedAuthority("ROLE_" + role))
            );
```
*   `Claims claims`: The decrypted JSON payload inside the JWT (which contains the user's ID, email, and role).
*   `UsernamePasswordAuthenticationToken`: We create Spring Security's official `Authentication` object.
*   **Params**: We pass the `Subject` (which is the User's database ID) as the principal, `null` for credentials (because the JWT itself proves they are authenticated), and a list of their authorities (e.g., `ROLE_RECRUITER`).

```java
            return chain.filter(exchange)
                    .contextWrite(ReactiveSecurityContextHolder.withAuthentication(auth));
```
*   **Crucial Line**: In traditional Spring, you'd save the auth object to a `ThreadLocal`. But in WebFlux (reactive), threads are shared between thousands of requests. We use `.contextWrite()` to attach the `Authentication` object to the reactive stream's context. This is what allows your Controllers to magically inject the `@AuthenticationPrincipal` or `Authentication` object later!

---

## 2. `JwtService.java` (The Cryptographer)

This class is responsible for actually generating and decrypting the JWTs using the `io.jsonwebtoken` library.

```java
    @Value("${jwt.secret}")
    private String secret;
```
*   `@Value`: Reads the `jwt.secret` property from your `application.yml` file. This is the master cryptographic key. If a hacker gets this, they can forge tokens.

```java
    private SecretKey getKey() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }
```
*   Converts your raw String secret into an HMAC-SHA cryptographically secure `SecretKey` object required by the JWT library.

```java
    public String generateToken(String userId, String email, String role) {
        return Jwts.builder()
                .subject(userId)
                .claim("email", email)
                .claim("role", role)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(getKey())
                .compact();
    }
```
*   **What is this?** This builds the JWT payload.
*   `subject(userId)`: Sets the `sub` (subject) field, a standard JWT field, to the database ID of the user.
*   `claim()`: Custom JSON fields. We embed their email and role so we don't have to hit the MongoDB database on every request to figure out who they are.
*   `signWith(getKey())`: Uses the HMAC-SHA algorithm and your master secret to mathematically sign the payload. If anyone tampers with the payload, the signature will break.
*   `compact()`: Compresses the JSON payload and signature into the final Base64-encoded String (the token).

---

## 3. `OtpService.java` (The Messenger)

Handles generating One-Time Passwords, saving them to Redis, and emailing them via SMTP.

```java
    private final ReactiveRedisTemplate<String, Object> redisTemplate;
    private final JavaMailSender mailSender;
```
*   `ReactiveRedisTemplate`: Used to save the OTP to memory.
*   `JavaMailSender`: Spring's built-in email client (configured in `application.yml` via SMTP).

```java
    public Mono<Void> sendOtp(String email, String purpose) {
        String otp = generateOtp();
        String key = "otp:" + purpose + ":" + email;
```
*   **Why is this required?** We need to know *what* the OTP is for (e.g., signup vs password reset). We construct a Redis Key like `otp:signup:john@gmail.com`.

```java
        return redisTemplate.opsForValue()
                .set(key, otp, Duration.ofMinutes(otpExpiryMinutes))
                .then(Mono.fromRunnable(() -> sendEmail(email, otp, purpose))
                        .subscribeOn(Schedulers.boundedElastic()))
                .then();
    }
```
*   `.set(key, otp, Duration)`: Saves the OTP to Redis and tells Redis to **automatically delete it** after 10 minutes (TTL).
*   `Mono.fromRunnable()`: Sending an email is a "blocking" operation (it takes a few seconds to talk to Google's SMTP server). Since WebFlux is non-blocking, if we ran this normally, it would freeze the entire server.
*   `subscribeOn(Schedulers.boundedElastic())`: This solves the blocking problem! It takes the email-sending task and hands it off to a separate, dedicated background thread pool (`boundedElastic`), allowing the main server threads to instantly respond to the user while the email sends in the background.

```java
    public Mono<Boolean> verifyOtp(String email, String otp, String purpose) {
        String key = "otp:" + purpose + ":" + email;
        return redisTemplate.opsForValue().get(key)
                .map(storedOtp -> storedOtp.toString().equals(otp))
                .defaultIfEmpty(false)
                .flatMap(valid -> {
                    if (valid) {
                        return redisTemplate.delete(key).thenReturn(true);
                    }
                    return Mono.just(false);
                });
    }
```
*   `get(key)`: Asks Redis if the key exists. If the 10 minutes have passed, Redis will return empty, `defaultIfEmpty(false)` takes over, and the OTP fails.
*   `.map(...)`: Checks if the user's provided OTP exactly matches what is in Redis.
*   If valid, we immediately `redisTemplate.delete(key)` so the user cannot reuse the same OTP twice.

---

## 4. `AuthService.java` (The Logic Layer)

This handles the actual database operations.

```java
    public Mono<AuthResponse> signupPractice(SignupPracticeRequest request) {
        return practiceUserRepository.findByEmail(request.email())
                .flatMap(existingUser -> {
                    if (existingUser.isEmailVerified()) {
                        return Mono.error(ApiException.conflict("Email already registered"));
                    }
                    existingUser.setName(request.name());
                    existingUser.setPasswordHash(passwordEncoder.encode(request.password()));
                    // ... updates other fields ...
                    return practiceUserRepository.save(existingUser);
                })
```
*   `findByEmail`: Queries MongoDB.
*   `flatMap(existingUser)`: This block ONLY executes if an existing user was found. 
*   **Why is this logic here?** If a user signs up but fails to verify their OTP, their account is stuck in an unverified state. If they try to sign up *again*, we don't want to throw an error. Instead, we overwrite their unverified data with their new data and let them try verifying the OTP again.

```java
                .switchIfEmpty(Mono.defer(() -> {
                    PracticeUser user = PracticeUser.builder()
                            .email(request.email())
                            .passwordHash(passwordEncoder.encode(request.password()))
                            .build();
                    return practiceUserRepository.save(user);
                }))
```
*   `switchIfEmpty`: This block ONLY executes if MongoDB returned nothing (a brand new user).
*   `Mono.defer()`: Ensures that the `builder()` object is only created lazily when needed.
*   `passwordEncoder.encode()`: Never store plain-text passwords! We use the BCrypt bean from `SecurityConfig` to irreversibly hash the password before saving it to MongoDB.

```java
                .flatMap(savedUser -> otpService.sendOtp(request.email(), "signup")
                        .thenReturn(new AuthResponse(savedUser.getId(), savedUser.getEmail(), ...)));
    }
```
*   Once the MongoDB `.save()` is complete, we chain (`flatMap`) a call to `otpService.sendOtp`. Finally, we return the `AuthResponse` DTO back to the Controller so the frontend knows the user was created successfully and an OTP is on the way.
