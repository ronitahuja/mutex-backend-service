# Java-Level Module Deep Dive: `auth`

Per your instructions, here is the exact, line-by-line, code-block style explanation of the **Authentication** module for every file and every method.

---

## 1. `JwtAuthFilter.java`

This file is responsible for intercepting HTTP requests to decode the JWT token.

```java
@Component
@RequiredArgsConstructor
@Slf4j
public class JwtAuthFilter implements WebFilter {
    private final JwtService jwtService;
```
* `@Component`: Registers this filter in the Spring Application Context.
* `implements WebFilter`: Required for Spring WebFlux reactive filters.

```java
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String authHeader = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
```
* `filter()`: The core method executed on every request.
* `exchange.getRequest().getHeaders().getFirst()`: Extracts the `Authorization` header from the incoming HTTP request.

```java
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return chain.filter(exchange);
        }
```
* If there is no token or it doesn't use the standard `Bearer` scheme, we skip filtering and let the request continue to authorization (which will block it if it's a secured route).

```java
        String token = authHeader.substring(7);
        if (!jwtService.isValid(token)) {
            log.warn("Invalid JWT token received");
            exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
            return exchange.getResponse().setComplete();
        }
```
* `substring(7)`: Removes "Bearer " to get the raw token string.
* `jwtService.isValid()`: Validates the token cryptographically. If invalid, logs a warning, sets the HTTP response status code to `401 Unauthorized` (HTTP 401), and completes the exchange to abort the request.

```java
        try {
            Claims claims = jwtService.parseToken(token);
            String role = (String) claims.get("role");
            UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                    claims.getSubject(),
                    null,
                    List.of(new SimpleGrantedAuthority("ROLE_" + role))
            );
```
* `jwtService.parseToken(token)`: Decrypts the token payload into `Claims`.
* `UsernamePasswordAuthenticationToken`: Creates the official Spring Security object. We pass the user ID (`claims.getSubject()`) and map the JWT role to a Spring `SimpleGrantedAuthority` (e.g., `ROLE_PRACTICE`).

```java
            return chain.filter(exchange)
                    .contextWrite(ReactiveSecurityContextHolder.withAuthentication(auth));
        } catch (Exception e) {
            log.warn("JWT processing error: {}", e.getMessage());
            exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
            return exchange.getResponse().setComplete();
        }
    }
}
```
* `.contextWrite(...)`: Because WebFlux is reactive, thread-locals don't work. This saves the authentication to the reactive context stream so controllers can access it.
* `catch`: If parsing fails unexpectedly, sets HTTP status to 401 and aborts the request.

---

## 2. `JwtService.java`

Handles cryptographic operations for JWTs.

```java
@Service
@Slf4j
public class JwtService {
    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expiration}")
    private long expiration;
```
* Injects the cryptographic secret and token expiration time from `application.yml`.

```java
    private SecretKey getKey() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }
```
* `getKey()`: Converts the raw string secret into a secure `SecretKey` object using HMAC-SHA algorithms required by the JWT specification.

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
* `generateToken()`: Builds the token payload.
* `subject(userId)`: Sets the primary subject (the database ID).
* `claim()`: Adds custom JSON fields so we don't have to query the database later to know their email or role.
* `signWith(getKey())`: Cryptographically signs the token.
* `compact()`: Encodes the final string.

```java
    public Claims parseToken(String token) {
        return Jwts.parser()
                .verifyWith(getKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
```
* `parseToken()`: Uses the secret key to verify the signature and return the decoded JSON payload.

```java
    public boolean isValid(String token) {
        try {
            parseToken(token);
            return true;
        } catch (Exception e) {
            log.debug("Token validation failed: {}", e.getMessage());
            return false;
        }
    }
```
* `isValid()`: A safe wrapper around `parseToken` that returns a boolean instead of throwing exceptions.

```java
    public String getUserId(String token) {
        return parseToken(token).getSubject();
    }

    public String getEmail(String token) {
        return (String) parseToken(token).get("email");
    }

    public String getRole(String token) {
        return (String) parseToken(token).get("role");
    }
}
```
* Helper methods to directly extract specific attributes from a raw token string.

---

## 3. `OtpService.java`

Handles generating and emailing OTPs using Redis.

```java
package com.mutex.auth.service;

import com.mutex.common.util.EmailUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.security.SecureRandom;
import java.time.Duration;
```
* `package com.mutex.auth.service;`: Places this service in the authentication service package namespace.
* `import com.mutex.common.util.EmailUtil;`: Imports the shared email sending helper.
* `import lombok.RequiredArgsConstructor;`: Generates constructor injection for final fields.
* `import lombok.extern.slf4j.Slf4j;`: Configures Lombok SLF4J logging utility.
* `import org.springframework.beans.factory.annotation.Value;`: Allows parsing application config values.
* `import org.springframework.data.redis.core.ReactiveRedisTemplate;`: Imports the Spring Redis template for reactive, non-blocking cache interactions.
* `import org.springframework.stereotype.Service;`: Declares this class as a Spring Service bean.
* `import reactor.core.publisher.Mono;`: Imports the Reactive Streams publisher representing 0 or 1 item.
* `import reactor.core.scheduler.Schedulers;`: Imports the WebFlux scheduler pool for wrapping blocking threads.
* `import java.security.SecureRandom;`: Used to produce secure, unpredictable random numbers.
* `import java.time.Duration;`: Represents time duration values.

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class OtpService {
    private static final SecureRandom random = new SecureRandom();
    private final ReactiveRedisTemplate<String, Object> redisTemplate;
    private final EmailUtil emailUtil;
```
* `@Service`: Instantiates this class as a Service component within Spring's Application Context.
* `@RequiredArgsConstructor`: Creates the constructor containing the two `final` fields, allowing Spring to auto-wire the dependencies.
* `@Slf4j`: Auto-creates a private static logger `log` in this class.
* `SecureRandom`: Creates a thread-safe, cryptographically strong random number generator.
* `redisTemplate`: Reactive template used to interact with Redis server.
* `emailUtil`: Autowired helper that wraps SMTP email sending logic.

```java
    @Value("${otp.expiry-minutes:10}")
    private int otpExpiryMinutes;

    @Value("${otp.length:6}")
    private int otpLength;
```
* `@Value("${otp.expiry-minutes:10}")`: Configures the lifespan of the OTP in Redis, defaulting to 10 minutes.
* `@Value("${otp.length:6}")`: Configures the character length of the generated OTP string, defaulting to 6.

```java
    private String generateOtp() {
        int bound = (int) Math.pow(10, otpLength);
        return String.format("%0" + otpLength + "d", random.nextInt(bound));
    }
```
* `generateOtp()`: Calculates the maximum boundary for the random integer using `10^otpLength`.
* `random.nextInt(bound)`: Generates a secure random integer between 0 (inclusive) and the boundary (exclusive).
* `String.format()`: Pads the random number with leading zeros up to `otpLength` to make sure it returns a fixed-length string (e.g. "003512" instead of "3512").

```java
    public Mono<Void> sendOtp(String email, String purpose) {
        String otp = generateOtp();
        String key = "otp:" + purpose + ":" + email;
        log.info("Generating OTP to {} for purpose: {}", email, purpose);
```
* `sendOtp(...)`: Initiates an asynchronous task to cache and send an OTP.
* `generateOtp()`: Mints a new OTP string.
* `key`: Assembles the Redis lookup key namespace format.
* `log.info(...)`: Log statement tracking OTP generation for developer reference.

```java
        return redisTemplate.opsForValue()
                .set(key, otp, Duration.ofMinutes(otpExpiryMinutes))
                .then(Mono.fromRunnable(() -> sendOtpEmail(email, otp, purpose))
                        .subscribeOn(Schedulers.boundedElastic()))
                .then();
    }
```
* `opsForValue().set(...)`: Non-blocking Redis call storing the OTP string at the specified key with an expiry time.
* `then(...)`: Reactive chain step executed only after the Redis set operation completes.
* `Mono.fromRunnable(...)`: Wraps the blocking, synchronous SMTP call in a reactive Mono.
* `subscribeOn(Schedulers.boundedElastic())`: Routes the email-sending runnable execution to the bounded elastic thread pool to prevent blocking the Netty event loop threads.
* `then()`: Discards the output payload, returning an empty `Mono<Void>` indicating completion.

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
* `verifyOtp(...)`: Validates whether the provided OTP matches the cached value in Redis.
* `opsForValue().get(key)`: Queries Redis for the cached OTP string.
* `map(...)`: Compares the user-provided OTP string with the retrieved value from Redis and returns a boolean.
* `defaultIfEmpty(false)`: Fallback returning `false` if the key does not exist or has expired in Redis.
* `flatMap(...)`: Decides next action based on validation result.
* `delete(key)`: If OTP is valid, deletes the key from Redis to prevent replay attacks.
* `thenReturn(true)`: Returns a `Mono<Boolean>` resolving to `true` upon successful deletion.
* `Mono.just(false)`: Returns `false` immediately if validation failed.

```java
    public Mono<Void> sendProjectInvitation(String email, String projectId, String projectName) {
        return Mono.fromRunnable(() -> {
            String subject = "You're invited to a coding challenge: " + projectName;
            String text = "Hello!\n\n" +
                    "You have been invited to complete a coding challenge: " + projectName + ".\n\n" +
                    "Please click the link below to start:\n" +
                    baseUrl + "/interview/" + projectId + "\n\n" +
                    "Good luck!\n\n" +
                    "- Mutex Team";

            emailUtil.sendEmail(email, subject, text);
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }
```
* `sendProjectInvitation(...)`: Mails an interview challenge invite to a candidate.
* `Mono.fromRunnable(...)`: Encapsulates the mail construct and dispatch.
* `subject` & `text`: Builds the email template structure. Uses `baseUrl` config.
* `emailUtil.sendEmail(...)`: Calls the shared utility class to execute the SMTP transaction.
* `subscribeOn(Schedulers.boundedElastic())`: Submits the runnable task to a background elastic thread.
* `then()`: Discards results and maps to `Mono<Void>` completion.

```java
    public Mono<Void> sendTenantOnboardingEmail(String email, String resetToken) {
        return Mono.fromRunnable(() -> {
            String subject = "Welcome to Mutex - Set your password";
            String text = "Hello!\n\n" +
                    "You have been added as a Tenant Admin on Mutex.\n\n" +
                    "Please click the link below to set your password and get onboarded:\n" +
                    baseUrl + "/tenant-admin/onboard?token=" + resetToken + "\n\n" +
                    "Welcome aboard!\n\n" +
                    "- Mutex Team";
            emailUtil.sendEmail(email, subject, text);
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }
```
* `sendTenantOnboardingEmail(...)`: Sends an invitation and password reset link to newly registered Tenant Admins.
* `baseUrl + "/tenant-admin/onboard?token=" + resetToken`: Constructs the secure onboarding link using the JWT token payload.
* `emailUtil.sendEmail(...)`: Invokes the SMTP sender utility to transmit the email.
* `subscribeOn(Schedulers.boundedElastic())`: Executes blocking SMTP operations on the boundedElastic scheduler pool.

```java
    private void sendOtpEmail(String to, String otp, String purpose) {
        String subject = "Mutex - Your OTP for " + purpose;
        String text = "Your OTP is: " + otp + "\n\n" +
                "This OTP expires in " + otpExpiryMinutes + " minutes.\n\n" +
                "Do not share this OTP with anyone.\n\n" +
                "- Mutex Team";

        emailUtil.sendEmail(to, subject, text);
    }
}
```
* `sendOtpEmail(...)`: Helper method encapsulating formatting logic for OTP notification email templates.
* `subject` & `text`: Builds the OTP message layout.
* `emailUtil.sendEmail(...)`: Invokes the SMTP sender utility to process the transaction.

---

## 4. `AuthService.java`

Handles the database interactions for user flows.

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class AuthService {
    private final PracticeUserRepository practiceUserRepository;
    private final RecruiterUserRepository recruiterUserRepository;
    private final TenantUserRepository tenantUserRepository;
    private final com.mutex.recruiter.repository.ProjectAccessRepository projectAccessRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final OtpService otpService;
```
*   `@Service`: Annotates this class as a Spring Service component.
*   `practiceUserRepository`: Accesses the candidate profile database.
*   `recruiterUserRepository`: Accesses the recruiter accounts.
*   `tenantUserRepository`: **New Dependency.** Accesses Tenant Admin organizational accounts.
*   `passwordEncoder`: Handles BCrypt cryptographic password matching.
*   `jwtService` and `otpService`: Injected dependencies to mint JWT security tokens and generate OTP codes.

```java
    public Mono<AuthResponse> signupPractice(SignupPracticeRequest request) {
        return practiceUserRepository.findByEmail(request.email())
                .flatMap(existingUser -> {
                    if (existingUser.isEmailVerified()) {
                        return Mono.error(ApiException.conflict("Email already registered"));
                    }
                    existingUser.setName(request.name());
                    existingUser.setPasswordHash(passwordEncoder.encode(request.password()));
                    existingUser.setUpdatedAt(LocalDateTime.now());
                    return practiceUserRepository.save(existingUser);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    PracticeUser user = PracticeUser.builder()
                            .id(UUID.randomUUID().toString())
                            .name(request.name())
                            .email(request.email())
                            .passwordHash(passwordEncoder.encode(request.password()))
                            .role(UserRole.PRACTICE)
                            .emailVerified(false)
                            .createdAt(LocalDateTime.now())
                            .updatedAt(LocalDateTime.now())
                            .build();
                    return practiceUserRepository.save(user);
                }))
                .flatMap(savedUser -> otpService.sendOtp(savedUser.getEmail(), "email-verification")
                        .thenReturn(new AuthResponse("Registration successful. Please verify your email with the OTP sent.", true)));
    }
```
*   `signupPractice(...)`: Registers a new practice candidate profile.
*   `practiceUserRepository.findByEmail(...)`: Searches MongoDB for an existing profile with this email.
*   `existingUser.isEmailVerified()`: Blocks registration if the email is already verified.
*   `switchIfEmpty(...)`: If the email is unregistered, constructs a new `PracticeUser` and saves it.
*   `otpService.sendOtp(...)`: Dispatches an verification OTP code to the user's email.
*   `thenReturn(...)`: Wraps success results inside an `AuthResponse` envelope.

```java
    public Mono<LoginResponse> loginTenantAdmin(LoginRequest request) {
        return tenantUserRepository.findByEmail(request.email())
                .switchIfEmpty(Mono.error(ApiException.unauthorized("Invalid email or password")))
                .flatMap(user -> {
                    if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
                        return Mono.error(ApiException.unauthorized("Invalid email or password"));
                    }
                    if (!user.isEmailVerified()) {
                        return Mono.error(ApiException.unauthorized("Please verify your email first"));
                    }
                    String token = jwtService.generateToken(user.getId(), user.getEmail(), user.getRole().name());
                    return Mono.just(new LoginResponse(token, user.getId(), user.getEmail(),
                            user.getName(), user.getRole().name(), user.isEmailVerified()));
                });
    }
```
*   `loginTenantAdmin(...)`: **New Method.** Authenticates a Tenant Admin user.
*   `tenantUserRepository.findByEmail(...)`: Looks up the account in the `tenant_users` collection.
*   `passwordEncoder.matches(...)`: Matches request password hash against the stored hash.
*   `!user.isEmailVerified()`: Enforces email verification checks.
*   `jwtService.generateToken(...)`: Generates a JWT token for the user.
*   `new LoginResponse(...)`: Emits the authenticated login credentials response wrapper.

```java
    public Mono<LoginResponse> loginPractice(LoginRequest request) {
        return practiceUserRepository.findByEmail(request.email())
                .switchIfEmpty(Mono.error(ApiException.unauthorized("Invalid email or password")))
                .flatMap(user -> {
                    if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
                        return Mono.error(ApiException.unauthorized("Invalid email or password"));
                    }
                    if (!user.isEmailVerified()) {
                        return Mono.error(ApiException.unauthorized("Please verify your email first"));
                    }
                    String token = jwtService.generateToken(user.getId(), user.getEmail(), user.getRole().name());
                    return Mono.just(new LoginResponse(token, user.getId(), user.getEmail(),
                            user.getName(), user.getRole().name(), user.isEmailVerified()));
                });
    }
```
*   `loginPractice(...)`: Authenticates a practice candidate.
*   `practiceUserRepository.findByEmail(...)`: Checks MongoDB for candidate profiles.
*   `passwordEncoder.matches(...)` and `generateToken(...)`: Compares passwords and issues a session JWT token.

```java
    public Mono<LoginResponse> verifyEmail(String email, String otp, String role) {
        return otpService.verifyOtp(email, otp, "email-verification")
                .flatMap(valid -> {
                    if (!valid) return Mono.error(ApiException.badRequest("Invalid or expired OTP"));
```
```
* `verifyEmail()`: Validates the OTP. Throws an error if invalid.

```java
                    if ("RECRUITER".equals(role)) {
                        return recruiterUserRepository.findByCompanyEmail(email)
                                // ... sets emailVerified = true and saves ...
                                .map(user -> {
                                    String token = jwtService.generateToken(...);
                                    return new LoginResponse(...);
                                });
                    } else {
                        // ... identical logic for practiceUserRepository ...
                    }
                });
    }
```
* Because we don't know which table the user is in based on email alone, we use the `role` parameter to query the correct table, activate their account, and instantly generate a login token so they don't have to log in again.

```java
    public Mono<AuthResponse> resendOtp(String email, String role) {
        String purpose = "email-verification";
        return otpService.sendOtp(email, purpose)
                .thenReturn(new AuthResponse("OTP resent successfully.", true));
    }
```
* `resendOtp()`: Simple wrapper to trigger `otpService.sendOtp()`.

```java
    public Mono<AuthResponse> sendCandidateOtp(String email, String recruiterProjectId) {
        String purpose = "project-access:" + recruiterProjectId;
        return otpService.sendOtp(email, purpose)
                .thenReturn(new AuthResponse("OTP sent successfully.", true));
    }
```
* `sendCandidateOtp()`: Candidates don't have accounts. We construct a dynamic purpose string `project-access:ID` to ensure the OTP is only valid for that specific test.

```java
    public Mono<LoginResponse> loginCandidate(String email, String otp, String recruiterProjectId) {
        String purpose = "project-access:" + recruiterProjectId;
        return otpService.verifyOtp(email, otp, purpose)
                .flatMap(valid -> {
                    if (!valid) return Mono.error(ApiException.badRequest("Invalid or expired OTP"));
```
* `loginCandidate()`: Verifies the project-scoped OTP.

```java
                    return projectAccessRepository.findByRecruiterProjectIdAndUserEmail(recruiterProjectId, email)
                            .switchIfEmpty(Mono.error(ApiException.forbidden("You do not have access to this project")))
                            .flatMap(access -> {
                                if (access.getActive() != 1) return Mono.error(ApiException.forbidden("Access has been revoked"));
                                if (access.getStartedAt() == null) access.setStartedAt(LocalDateTime.now());
                                access.setOtpVerified(true);
                                return projectAccessRepository.save(access)
                                        .map(savedAccess -> {
                                            String token = jwtService.generateToken(email, email, "CANDIDATE");
                                            return new LoginResponse(token, email, email, email, "CANDIDATE", true);
                                        });
                            });
                });
    }
```
* Once OTP is verified, checks the `ProjectAccess` table to ensure the recruiter invited them.
* Checks `getActive() != 1` to ensure the recruiter hasn't revoked access.
* Sets `startedAt` for the timer and generates a JWT with `CANDIDATE` role.

```java
    public Mono<UserProfile> getCurrentUser(String userId, String role) {
        if ("CANDIDATE".equals(role)) {
            return Mono.just(new CandidateProfileResponse(userId, userId, role));
        }
        if ("RECRUITER".equals(role)) {
            return recruiterUserRepository.findById(userId)
                    .switchIfEmpty(Mono.error(ApiException.notFound("User not found")))
                    .map(user -> new RecruiterProfileResponse(
                            user.getId(),
                            user.getCompanyEmail(),
                            user.getName(),
                            user.getCompanyName(),
                            user.getCompanyWebsite(),
                            user.getRole().name(),
                            user.isEmailVerified()
                    ));
        }
        if ("TENANT_ADMIN".equals(role)) {
            return tenantUserRepository.findById(userId)
                    .switchIfEmpty(Mono.error(ApiException.notFound("User not found")))
                    .map(user -> new TenantAdminProfileResponse(
                            user.getId(),
                            user.getEmail(),
                            user.getName(),
                            user.getCompanyName(),
                            user.getRole().name()
                    ));
        } else {
            return practiceUserRepository.findById(userId)
                    .switchIfEmpty(Mono.error(ApiException.notFound("User not found")))
                    .map(user -> new PracticeProfileResponse(
                            user.getId(),
                            user.getEmail(),
                            user.getName(),
                            user.getCollege(),
                            user.getDob(),
                            user.getPassoutYear(),
                            user.getCurrentCompany(),
                            user.getLinkedinProfile(),
                            user.getRole().name(),
                            user.isEmailVerified()
                    ));
        }
    }
}
```
* `getCurrentUser(String userId, String role)`: Retrieves the profile details for the authenticated user, returning it as a `UserProfile` marker interface.
* `if ("CANDIDATE".equals(role))`: Checks if the user is a temporary interview candidate.
* `return Mono.just(...)`: Instantiates and returns a minimal `CandidateProfileResponse` immediately since candidates do not have persistent user accounts in MongoDB.
* `if ("RECRUITER".equals(role))`: Checks if the authenticated user is a Recruiter.
* `recruiterUserRepository.findById(userId)`: Queries the Recruiter repository by ID.
* `switchIfEmpty(Mono.error(...))`: Returns an HTTP 404 ApiException if no recruiter record matches the provided ID.
* `map(user -> new RecruiterProfileResponse(...))`: Converts the database model `RecruiterUser` into a safe DTO, extracting public attributes like company email, name, company name, website, role name, and email verification status, and explicitly excluding password hashes.
* `else`: Fallback block for practice users.
* `practiceUserRepository.findById(userId)`: Queries the Practice User repository by ID.
* `switchIfEmpty(...)`: Produces an HTTP 404 error if the user is not found.
* `map(user -> new PracticeProfileResponse(...))`: Constructs the safe `PracticeProfileResponse` DTO mapping name, email, college, date of birth, graduation year, company, LinkedIn, role, and email verification status.

---

## 5. `AuthController.java`

Maps incoming HTTP routes to `AuthService` logic.

```java
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Authentication", description = "User authentication and registration")
public class AuthController {
    private final AuthService authService;
```
* `@RestController`: Exposes this class as a REST API.

```java
    @PostMapping("/signup/practice")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Register a new practice user")
    public Mono<ApiResponse<AuthResponse>> signupPractice(@Valid @RequestBody SignupPracticeRequest request) {
        log.info("Practice user signup: {}", request.email());
        return authService.signupPractice(request)
                .map(resp -> ApiResponse.success("Registration successful", resp));
    }
```
* Receives a POST to `/signup/practice`. `@Valid` ensures the payload passes DTO constraints. Wraps the result in an `ApiResponse`.

```java
    @PostMapping("/login/tenant-admin")
    @Operation(summary = "Login as tenant admin")
    public Mono<ApiResponse<LoginResponse>> loginTenantAdmin(@Valid @RequestBody LoginRequest request) {
        return authService.loginTenantAdmin(request)
                .map(resp -> ApiResponse.success("Login successful", resp));
    }
```
* `@PostMapping("/login/tenant-admin")`: Maps HTTP POST requests on `/api/auth/login/tenant-admin` to this handler.
* `@Operation(summary = "Login as tenant admin")`: OpenAPI swagger specification description.
* `loginTenantAdmin(@Valid @RequestBody LoginRequest request)`: Authenticates tenant admin credentials, triggering validation on the request body.
* `authService.loginTenantAdmin(request)`: Triggers AuthService logic to verify credentials and generate a JWT session token.
* `map(resp -> ApiResponse.success(...))`: Wraps the successful `LoginResponse` object into a standardized API success envelope.

```java
    @PostMapping("/login/practice")
    @Operation(summary = "Login as practice user")
    public Mono<ApiResponse<LoginResponse>> loginPractice(@Valid @RequestBody LoginRequest request) {
        return authService.loginPractice(request)
                .map(resp -> ApiResponse.success("Login successful", resp));
    }
```
* `@PostMapping("/login/practice")`: Maps HTTP POST requests on `/api/auth/login/practice` to this handler.
* `loginPractice(@Valid @RequestBody LoginRequest request)`: Receives credentials for developer/practice accounts.
* `authService.loginPractice(request)`: Invokes AuthService practice authentication flow.
* `map(...)`: Wraps resulting user session info and JWT token into a successful `ApiResponse`.

```java
    @PostMapping("/login/recruiter")
    @Operation(summary = "Login as recruiter user")
    public Mono<ApiResponse<LoginResponse>> loginRecruiter(@Valid @RequestBody LoginRequest request) {
        return authService.loginRecruiter(request)
                .map(resp -> ApiResponse.success("Login successful", resp));
    }
```
* `@PostMapping("/login/recruiter")`: Maps HTTP POST requests on `/api/auth/login/recruiter` to this handler.
* `loginRecruiter(@Valid @RequestBody LoginRequest request)`: Receives recruiter credentials payload.
* `authService.loginRecruiter(request)`: Checks credentials against recruiter collection.
* `map(...)`: Returns the credentials envelope in a success wrapper.

```java
    @PostMapping("/verify-email")
    @Operation(summary = "Verify email with OTP and get auth token")
    public Mono<ApiResponse<LoginResponse>> verifyEmail(
            @RequestParam String email,
            @RequestParam String otp,
            @RequestParam(defaultValue = "PRACTICE") String role) {
        return authService.verifyEmail(email, otp, role)
                .map(resp -> ApiResponse.success("Email verified. Welcome to Mutex!", resp));
    }
```
* `@PostMapping("/verify-email")`: Maps HTTP POST requests on `/api/auth/verify-email`.
* `@RequestParam String email, @RequestParam String otp`: Receives user email and the 6-digit OTP code as request parameters.
* `@RequestParam(defaultValue = "PRACTICE") String role`: Identifies the target user role database collection to activate, defaulting to `PRACTICE`.
* `authService.verifyEmail(email, otp, role)`: Verifies the OTP code's validity and marks the user's email as verified.
* `map(...)`: Returns the session login token response indicating successful email verification.

```java
    @PostMapping("/resend-otp")
    @Operation(summary = "Resend OTP for email verification")
    public Mono<ApiResponse<AuthResponse>> resendOtp(
            @RequestParam String email,
            @RequestParam(defaultValue = "PRACTICE") String role) {
        return authService.resendOtp(email, role)
                .map(resp -> ApiResponse.success("OTP sent", resp));
    }
```
* `@PostMapping("/resend-otp")`: Maps HTTP POST requests on `/api/auth/resend-otp`.
* `@RequestParam String email, String role`: Receives the target email and the role associated with the account.
* `authService.resendOtp(email, role)`: Invalidates existing OTPs and triggers OTP mail transmission.
* `map(...)`: Returns success message indicating the verification code has been re-dispatched.

```java
    @PostMapping("/send-candidate-otp")
    @Operation(summary = "Send OTP to candidate for a specific project")
    public Mono<ApiResponse<AuthResponse>> sendCandidateOtp(
            @RequestParam String email,
            @RequestParam String projectId) {
        return authService.sendCandidateOtp(email, projectId)
                .map(resp -> ApiResponse.success("OTP sent", resp));
    }
```
* `@PostMapping("/send-candidate-otp")`: Maps HTTP POST requests on `/api/auth/send-candidate-otp`.
* `@RequestParam String email, String projectId`: Extracts candidate email and the specific exam/project ID.
* `authService.sendCandidateOtp(email, projectId)`: Creates a project-scoped OTP allowing candidates to access the interview session.
* `map(...)`: Standardizes output into a success message wrapper.

```java
    @PostMapping("/login/candidate")
    @Operation(summary = "Login as candidate for an interview project")
    public Mono<ApiResponse<LoginResponse>> loginCandidate(
            @RequestParam String email,
            @RequestParam String otp,
            @RequestParam String projectId) {
        return authService.loginCandidate(email, otp, projectId)
                .map(resp -> ApiResponse.success("Login successful. Interview session started.", resp));
    }
```
* `@PostMapping("/login/candidate")`: Maps HTTP POST requests on `/api/auth/login/candidate`.
* `loginCandidate(@RequestParam String email, @RequestParam String otp, @RequestParam String projectId)`: Ingests candidate verification parameters.
* `authService.loginCandidate(email, otp, projectId)`: Matches the code against the project-access token logic, initializing their workspace context.
* `map(...)`: Emits a `LoginResponse` containing a temporary CANDIDATE-level JWT session key.


```java
    @GetMapping("/me")
    @Operation(summary = "Get current user info", security = @SecurityRequirement(name = "Bearer Authentication"))
    public Mono<ApiResponse<Object>> getCurrentUser(Authentication authentication) {
        String userId = authentication.getName();
        String role = authentication.getAuthorities().stream()
                .findFirst()
                .map(a -> a.getAuthority().replace("ROLE_", ""))
                .orElse("PRACTICE");
        return authService.getCurrentUser(userId, role)
                .map(user -> ApiResponse.success(user));
    }
}
```
* `getCurrentUser()`: Injects `Authentication` (provided by `JwtAuthFilter`). Extracts the user ID and strips the `ROLE_` prefix from their authorities before fetching their profile.

---

## 6. DTOs and Models

### Models (Database Entities)
*   **`PracticeUser.java`**: Fields: `id`, `name`, `email`, `passwordHash`, `college`, `dob`, `passoutYear`, `currentCompany`, `linkedinProfile`, `role` (Enum), `emailVerified`, `active`, `createdAt`, `updatedAt`.
*   **`TenantUser.java`**: Fields: `id`, `name`, `email`, `passwordHash`, `phone`, `companyName`, `companyLogoKey`, `role` (Enum), `active`, `createdAt`, `updatedAt`.
*   **`RecruiterUser.java`**: Fields: `id`, `name`, `companyEmail`, `passwordHash`, `tenantId`, `role` (Enum), `emailVerified`, `active`, `createdAt`, `updatedAt`.
*   **`UserRole.java`**: Enum containing constants: `PRACTICE`, `RECRUITER`, `ADMIN`, `CANDIDATE`, `TENANT_ADMIN`.

### Repositories (Database Access)
*   **`PracticeUserRepository.java`**: `extends ReactiveMongoRepository<PracticeUser, String>`. Adds `findByEmail(String email)`.
*   **`TenantUserRepository.java`**: `extends ReactiveMongoRepository<TenantUser, String>`. Adds `findByEmail(String email)`.
*   **`RecruiterUserRepository.java`**: `extends ReactiveMongoRepository<RecruiterUser, String>`. Adds `findByCompanyEmail(String companyEmail)`.

### DTOs (Request/Response Payloads)

#### `UserProfile.java`
A marker interface that acts as a generic parent type for all profile DTO responses.
```java
package com.mutex.auth.dto;

public interface UserProfile {
}
```
* `package com.mutex.auth.dto;`: Defines the package namespace.
* `public interface UserProfile`: Declares the interface signature.

#### `CandidateProfileResponse.java`
Minimal public data DTO representation for an active candidate session.
```java
package com.mutex.auth.dto;

public record CandidateProfileResponse(
    String id,
    String email,
    String role
) implements UserProfile {}
```
* `package com.mutex.auth.dto;`: Defines the package namespace.
* `public record CandidateProfileResponse(...)`: Declares a Java record representing candidate profile data.
* `String id`: The candidate's identifier (email).
* `String email`: The candidate's email address.
* `String role`: The user's role ("CANDIDATE").
* `implements UserProfile`: Implements the user profile marker interface.

#### `PracticeProfileResponse.java`
Safe, public data model returned for a practice user, excluding password hashes.
```java
package com.mutex.auth.dto;

import java.time.LocalDate;

public record PracticeProfileResponse(
    String id,
    String email,
    String name,
    String college,
    LocalDate dob,
    Integer passoutYear,
    String currentCompany,
    String linkedinProfile,
    String role,
    boolean emailVerified
) implements UserProfile {}
```
* `package com.mutex.auth.dto;`: Defines the package namespace.
* `import java.time.LocalDate;`: Imports the date class.
* `public record PracticeProfileResponse(...)`: Declares the Java record.
* `String id`: Unique database identifier.
* `String email`: Contact email address.
* `String name`: User's display name.
* `String college`: University or college name.
* `LocalDate dob`: Date of birth.
* `Integer passoutYear`: Graduation year.
* `String currentCompany`: Employer name (nullable/optional).
* `String linkedinProfile`: Link to social profile (nullable/optional).
* `String role`: The user's role ("PRACTICE").
* `boolean emailVerified`: Verification status flags.
* `implements UserProfile`: Marks as user profile interface type.

#### `RecruiterProfileResponse.java`
Safe representation of a recruiter's profile details.
```java
package com.mutex.auth.dto;

public record RecruiterProfileResponse(
    String id,
    String companyEmail,
    String name,
    String companyName,
    String companyWebsite,
    String role,
    boolean emailVerified
) implements UserProfile {}
```
* `package com.mutex.auth.dto;`: Defines the package.
* `public record RecruiterProfileResponse(...)`: Declares the record.
* `String id`: Unique database identifier.
* `String companyEmail`: Professional email address.
* `String name`: Recruiter's full name.
* `String companyName`: Associated employer name.
* `String companyWebsite`: URL of company.
* `String role`: The user's role ("RECRUITER").
* `boolean emailVerified`: Verification status flags.
* `implements UserProfile`: Marks as user profile interface type.

#### `AuthResponse.java`
Response model for signup flows indicating if the user requires OTP validation.
```java
package com.mutex.auth.dto;

public record AuthResponse(
        String message,
        boolean requiresOtp
) {
}
```
* `package com.mutex.auth.dto;`: Defines the package.
* `public record AuthResponse(...)`: Declares the record.
* `String message`: Descriptive status message.
* `boolean requiresOtp`: Indicates whether OTP verification is required to complete authentication.

#### `LoginRequest.java`
Request body model used for submitting user credentials.
```java
package com.mutex.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotBlank @Email String email,
        @NotBlank @Size(min = 6) String password
) {
}
```
* `package com.mutex.auth.dto;`: Defines the package.
* `import jakarta.validation.constraints...`: Imports bean validation annotations.
* `public record LoginRequest(...)`: Declares the record.
* `@NotBlank @Email String email`: Validates email is not empty and conforms to email patterns.
* `@NotBlank @Size(min = 6) String password`: Validates password is not empty and has a minimum length of 6 characters.

#### `LoginResponse.java`
Payload returned upon a successful authentication/login.
```java
package com.mutex.auth.dto;

public record LoginResponse(
        String token,
        String userId,
        String email,
        String name,
        String role,
        boolean emailVerified
) {
}
```
* `package com.mutex.auth.dto;`: Defines the package.
* `public record LoginResponse(...)`: Declares the record.
* `String token`: Generated JWT token.
* `String userId`: User database identifier.
* `String email`: User email address.
* `String name`: User full name.
* `String role`: Active user role string.
* `boolean emailVerified`: Accounts email verification state.

#### `SignupPracticeRequest.java`
Request body payload validating student/developer signup submissions.
```java
package com.mutex.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record SignupPracticeRequest(
        @NotBlank @Size(min = 2, max = 100) String name,
        @NotBlank @Email String email,
        @NotBlank @Size(min = 8, max = 100) String password,
        String college,
        LocalDate dob,
        Integer passoutYear,
        String currentCompany,
        String linkedinProfile
) {
}
```
* `package com.mutex.auth.dto;`: Defines the package.
* `import jakarta.validation.constraints...`: Imports validations.
* `import java.time.LocalDate;`: Imports the date model.
* `public record SignupPracticeRequest(...)`: Declares the record.
* `@NotBlank @Size(min = 2, max = 100) String name`: Validates name is not blank and is between 2 and 100 characters.
* `@NotBlank @Email String email`: Validates email is not blank and is formatted correctly.
* `@NotBlank @Size(min = 8, max = 100) String password`: Validates password is not blank and is between 8 and 100 characters.
* `String college` & `LocalDate dob` & `Integer passoutYear`: Fields mapping college name, date of birth, and graduation year.
* `String currentCompany` & `String linkedinProfile`: Optional fields mapping user's current employer and LinkedIn profile.


#### `TenantAdminProfileResponse.java`
Safe representation of a tenant admin's profile details.
```java
package com.mutex.auth.dto;

public record TenantAdminProfileResponse(
    String id,
    String email,
    String name,
    String companyName,
    String role
) implements UserProfile {}
```
* `package com.mutex.auth.dto;`: Defines the package.
* `public record TenantAdminProfileResponse(...)`: Declares the record.
* `String id`: Unique database identifier.
* `String email`: Professional email address.
* `String name`: Admin's full name.
* `String companyName`: Associated employer name.
* `String role`: The user's role ("TENANT_ADMIN").
* `implements UserProfile`: Marks as user profile interface type.

