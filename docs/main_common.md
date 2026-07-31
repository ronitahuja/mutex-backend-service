# Java-Level Module Deep Dive: `main` and `common`

Last reviewed: 2026-07-31

This document provides the exact line-by-line, code-block style explanation of the foundational infrastructure of the Mutex backend. This includes the application entrypoint (`MainApplication.java`) and the ubiquitous `common` package (which houses global utilities like AES encryption and REST exception handling).

---

## 1. `MainApplication.java`

The root entrypoint for the entire Spring Boot application.

```java
package com.mutex.main;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.data.mongodb.repository.config.EnableReactiveMongoRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = "com.mutex")
@EnableReactiveMongoRepositories(basePackages = "com.mutex")
@EnableScheduling
public class MainApplication {
    public static void main(String[] args) {
        SpringApplication.run(MainApplication.class, args);
    }
}
```
*   `@SpringBootApplication(scanBasePackages = "com.mutex")`: By default, Spring only scans the package it is located in (`com.mutex.main`). Because the application is highly modularized, this annotation is explicitly overridden to scan the root `com.mutex` package, forcing Spring to discover all Controllers and Services across the 11 different modules.
*   `@EnableReactiveMongoRepositories(basePackages = "com.mutex")`: Required to activate Spring Data MongoDB's reactive (non-blocking) driver instead of the standard synchronous driver.
*   `@EnableScheduling`: Activates fixed-deadline maintenance. `ProjectSessionService` atomically marks elapsed active attempts `EXPIRED` every 30 seconds when the browser did not complete timeout; `DockerTerminalService` scans elapsed runtime rows once per minute. Cleanup is deadline based, never an idle-container timeout.

---

## 2. `EncryptionUtil.java` (in `common.util`)

Provides highly secure, military-grade AES-256-GCM encryption. This is used by the `auth` module to encrypt sensitive Recruiter credentials before saving them to the MongoDB database.

```java
@Component
public class EncryptionUtil {

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_LENGTH = 128;

    @Value("${encryption.key}")
    private String encryptionKey;
```
*   `AES/GCM/NoPadding`: Uses Galois/Counter Mode (GCM). Unlike ECB or CBC, GCM is an authenticated encryption algorithm. It verifies both the secrecy of the data AND the integrity/authenticity (preventing malicious tampering).
*   Pulls the master `encryption.key` from `application.yml` (or environment variables).

```java
    private SecretKeySpec getKey() {
        byte[] keyBytes = encryptionKey.getBytes(StandardCharsets.UTF_8);
        // Pad or truncate to 32 bytes for AES-256
        byte[] key = new byte[32];
        System.arraycopy(keyBytes, 0, key, 0, Math.min(keyBytes.length, 32));
        return new SecretKeySpec(key, "AES");
    }
```
*   `getKey()`: AES-256 requires exactly a 32-byte (256-bit) key. If the `application.yml` key is shorter or longer, this method forces it to exactly 32 bytes via array copying.

```java
    public String encrypt(String plainText) {
        if (plainText == null || plainText.isEmpty()) {
            return plainText;
        }
        try {
            byte[] iv = new byte[GCM_IV_LENGTH];
            new SecureRandom().nextBytes(iv);
```
*   `encrypt()`: First, it generates a cryptographically secure 12-byte Initialization Vector (IV). A unique IV ensures that encrypting the same password twice yields completely different ciphertexts.

```java
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            GCMParameterSpec parameterSpec = new GCMParameterSpec(GCM_TAG_LENGTH, iv);
            cipher.init(Cipher.ENCRYPT_MODE, getKey(), parameterSpec);

            byte[] encrypted = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));
```
*   Initializes the `Cipher` engine and executes the encryption.

```java
            byte[] combined = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);

            return Base64.getEncoder().encodeToString(combined);
        } catch (Exception e) {
            throw new RuntimeException("Encryption failed", e);
        }
    }
```
*   Because the decryption process *requires* the exact same IV to work, it prepends the 12-byte IV to the front of the encrypted payload.
*   Finally, it encodes the binary array into a readable Base64 string so it can be safely stored as plain text in the MongoDB JSON documents.

```java
    public String decrypt(String encryptedText) {
        // ... sanity checks ...
        try {
            byte[] combined = Base64.getDecoder().decode(encryptedText);
            byte[] iv = new byte[GCM_IV_LENGTH];
            byte[] encrypted = new byte[combined.length - GCM_IV_LENGTH];
            
            System.arraycopy(combined, 0, iv, 0, iv.length);
            System.arraycopy(combined, iv.length, encrypted, 0, encrypted.length);

            Cipher cipher = Cipher.getInstance(ALGORITHM);
            GCMParameterSpec parameterSpec = new GCMParameterSpec(GCM_TAG_LENGTH, iv);
            cipher.init(Cipher.DECRYPT_MODE, getKey(), parameterSpec);

            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new RuntimeException("Decryption failed", e);
        }
    }
}
```
*   `decrypt()`: Reverses the process. Decodes the Base64, slices off the first 12 bytes to recover the IV, and uses the master key to decrypt the remaining payload.

---

## 3. `EmailUtil.java` (in `common.util`)

A highly reusable, generic utility class for sending outbound SMTP emails.

```java
@Component
@RequiredArgsConstructor
@Slf4j
public class EmailUtil {

    private final JavaMailSender mailSender;

    @Value("${spring.mail.username}")
    private String fromEmail;
```
*   `@Component`: Registers this utility as a singleton bean.
*   `JavaMailSender`: The underlying Spring Boot SMTP client.
*   Pulls the `fromEmail` address dynamically from `application.yml`.

*   `sendEmail()`: A fully generic method. Any service in the application can use this to send emails without worrying about the underlying configuration.
*   Message bodies are never logged because they may contain OTPs, invitation links, or other secrets.

```java
    SimpleMailMessage message = new SimpleMailMessage();
    message.setFrom(fromEmail);
    message.setTo(to);
    message.setSubject(subject);
    message.setText(body);
    mailSender.send(message);
}
```
*   Delivery failures propagate to the owning use case. Invitation sharing persists `DELIVERY_FAILED` and returns safe dependency feedback instead of reporting a false success.

### Public website contact

`PublicContactController` exposes only exact `POST /api/public/contact`.
`PublicContactRequest` validates name, email, company, a 2,000-character
message, and the hidden `website` honeypot. `PublicContactService` silently
accepts honeypot submissions without mail, hashes the normalized address for
Redis keys, and atomically permits at most three submissions per address and
100 total submissions per one-hour window. It sends a fixed-subject plain-text
mail to `CONTACT_RECIPIENT_EMAIL` (falling back to `MAIL_USERNAME`) on bounded
elastic. It does not persist contact content or log the body/address.

---

## 4. `GlobalExceptionHandler.java` (in `common.exception`)

A central interceptor that catches any Java Exceptions thrown anywhere in the application and cleanly translates them into standardized JSON HTTP responses.

```java
@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {
```
*   `@RestControllerAdvice`: A powerful AOP (Aspect-Oriented Programming) annotation. It wraps every single Controller method in the entire app with a `try-catch` block.

```java
    @ExceptionHandler(ApiException.class)
    public Mono<ResponseEntity<ApiResponse<Object>>> handleApiException(ApiException ex) {
        log.warn("API Exception: {} - {}", ex.getStatus(), ex.getMessage());
        return Mono.just(ResponseEntity
                .status(ex.getStatus())
                .body(ApiResponse.error(ex.getMessage(), ex.getCode())));
    }
```
*   `handleApiException()`: Catches custom `ApiException` objects thrown by business logic (e.g., `throw ApiException.notFound("User missing")`). It dynamically sets the HTTP status and exposes the exception's stable product code so clients can classify recoverable states without parsing the user-facing message.

```java
    @ExceptionHandler(WebExchangeBindException.class)
    public Mono<ResponseEntity<ApiResponse<Map<String, String>>>> handleValidationException(
            WebExchangeBindException ex) {
        Map<String, String> errors = new HashMap<>();
        ex.getBindingResult().getAllErrors().forEach(error -> {
            if (error instanceof FieldError fieldError) {
                errors.put(fieldError.getField(), fieldError.getDefaultMessage());
            } else {
                errors.put(error.getObjectName(), error.getDefaultMessage());
            }
        });
        log.warn("Validation errors: {}", errors);
        return Mono.just(ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.<Map<String, String>>builder()
                        .success(false)
                        .message("Validation failed")
                        .data(errors)
                        .build()));
    }
```
*   `handleValidationException()`: Catches validation errors triggered by the `@Valid` annotation on Controller payloads (e.g., if a user submits an invalid email format). It parses the internal Spring constraint violations into a clean `{ "email": "must be a valid email" }` map.

```java
    @ExceptionHandler(IllegalArgumentException.class)
    public Mono<ResponseEntity<ApiResponse<Object>>> handleIllegalArgument(...) { ... }

    @ExceptionHandler(Exception.class)
    public Mono<ResponseEntity<ApiResponse<Object>>> handleGenericException(Exception ex) {
        log.error("Unhandled exception: {}", ex.getMessage(), ex);
        return Mono.just(ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("An unexpected error occurred. Please try again later.")));
    }
}
```
*   `handleGenericException()`: The ultimate fallback. If a NullPointerException or Database timeout occurs, it catches it here, logs the massive stack trace for the developers, but only returns a polite, secure "unexpected error" message to the user (preventing leakage of sensitive stack traces).

---

## 5. `ApiException.java` & `ApiResponse.java`

*   **`ApiException.java`**: A custom `RuntimeException` with static factory methods for rapid error throwing (e.g., `ApiException.unauthorized("Invalid JWT")`).
*   **`ApiResponse.java`**: A generic wrapper class. Ensures every single API endpoint in the entire platform returns JSON in exactly this format:
    ```json
    {
      "success": true,
      "message": "Operation completed",
      "code": null,
      "data": { ... }
    }
    ```
    Error responses may set `code` to a stable value such as `CANDIDATE_VERIFICATION_REQUIRED`.

## Candidate lifecycle response semantics

Candidate Submit, Finish, and timeout all use `ApiResponse`, but they are not
interchangeable:

| Endpoint | Success data | Success message | Ended state |
|---|---|---|---|
| `POST /api/candidate/projects/{id}/submit` | `ExecutionResult` | `Tests completed` | No; remains `ACTIVE` |
| `POST /api/candidate/projects/{id}/finish` | `ProjectResponse` | `Test finished` | `COMPLETED` |
| `POST /api/candidate/projects/{id}/timeout` | `ProjectResponse` | `Interview ended and submitted automatically` | Terminal `SUBMITTED` projected as Completed |

Clients must branch on endpoint/state, not on the presence of the word
“submitted” in historical text.

Important candidate codes/statuses include:

| Condition | HTTP/product handling |
|---|---|
| Missing exact OTP-verified invitation start | `403`, `CANDIDATE_VERIFICATION_REQUIRED` where applicable |
| Fixed deadline elapsed | `410`, `CANDIDATE_SESSION_EXPIRED` |
| Explicitly completed session | `410`, `CANDIDATE_SESSION_COMPLETED` |
| Non-resumable submitted session | `410`, `CANDIDATE_SESSION_SUBMITTED` |
| Finish called for another ended state | `409` safe conflict |
| Timeout called before deadline | `409` safe conflict |
| Test execution without running terminal | `409` safe conflict |

A future-deadline legacy `SUBMITTED` row is normalized before active workspace
operations, so it must not repeatedly emit `CANDIDATE_SESSION_SUBMITTED`. The
compatibility repair is session/service logic, not a global exception-handler
special case.

The global handler may log safe state/status context, but candidate source,
test expectations, tokens, recording bytes/keys, environment values, and
credentials must never be included in lifecycle error messages.
