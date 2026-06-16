# Java-Level Module Deep Dive: `main` & `common`

These are the foundational building blocks of the application. `main` is the entry point that boots up the entire Spring Boot server, and `common` contains all the shared utilities (like standardized API responses and Error Handling) that every other module relies on.

---

## 1. The `main` Module

This module only contains one file: the entry point.

### `MainApplication.java`
```java
package com.mutex;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.data.mongodb.repository.config.EnableReactiveMongoRepositories;
import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication
@EnableReactiveMongoRepositories(basePackages = "com.mutex")
@ComponentScan(basePackages = "com.mutex")
@EnableAsync
public class MainApplication {
    public static void main(String[] args) {
        SpringApplication.run(MainApplication.class, args);
    }
}
```
*   `@SpringBootApplication`: A massive wrapper annotation. It tells Spring to auto-configure an embedded web server (Netty, because we use WebFlux) and start scanning for components.
*   `@EnableReactiveMongoRepositories`: We explicitly tell Spring to scan the entire `com.mutex` package for any interfaces extending `ReactiveMongoRepository` and dynamically generate the database implementations for them at runtime.
*   `@ComponentScan`: Tells Spring to look in every folder for classes annotated with `@Service`, `@RestController`, or `@Configuration` and load them into RAM as Singleton beans.
*   `@EnableAsync`: Turns on Spring's asynchronous processing engine (enabling `@Async` annotations and thread pools used by the `OtpService` to send emails in the background).
*   `SpringApplication.run()`: The absolute start of the program. It launches the JVM, binds to port 8080, and starts accepting traffic.

---

## 2. The `common` Module

This module ensures that no matter which developer works on which module, the API responses and Error structures remain 100% consistent across the entire backend.

### `ApiResponse.java`
Every single successful HTTP request in the system returns this exact object.

```java
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ApiResponse<T> {
    private boolean success;
    private String message;
    private T data;

    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(true, "Success", data);
    }

    public static <T> ApiResponse<T> success(String message, T data) {
        return new ApiResponse<>(true, message, data);
    }

    public static <T> ApiResponse<T> error(String message) {
        return new ApiResponse<>(false, message, null);
    }
}
```
*   `<T>`: Generics! This allows the frontend to always expect the JSON payload to look like `{ "success": true, "message": "...", "data": {...} }`. The `data` can be a single User, a List of Projects, or just a boolean.
*   The `static` helper methods (`success()`, `error()`) act as syntactical sugar so developers can write `return ApiResponse.success(user)` instead of writing `new ApiResponse<>(true, "Success", user)` everywhere.

### `ApiException.java`
When something goes wrong (e.g., User Not Found), we don't throw standard Java `RuntimeException`s because they return ugly 500 server errors. We throw this instead.

```java
@Getter
public class ApiException extends RuntimeException {
    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public static ApiException badRequest(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }

    public static ApiException notFound(String message) {
        return new ApiException(HttpStatus.NOT_FOUND, message);
    }

    public static ApiException unauthorized(String message) {
        return new ApiException(HttpStatus.UNAUTHORIZED, message);
    }

    public static ApiException conflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, message);
    }

    public static ApiException forbidden(String message) {
        return new ApiException(HttpStatus.FORBIDDEN, message);
    }
}
```
*   `@Getter`: Lombok auto-generates `getStatus()` so we can read the HTTP code later.
*   The static factories (e.g., `unauthorized()`) make the code read like English: `Mono.error(ApiException.unauthorized("Invalid JWT"))`. It maps directly to HTTP Status Codes like 401, 404, or 409 (Conflict).

### `GlobalExceptionHandler.java`
This is the ultimate safety net. It catches *every* exception thrown anywhere in the application before it reaches the user's browser.

```java
@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    @ExceptionHandler(ApiException.class)
    public Mono<ResponseEntity<ApiResponse<Void>>> handleApiException(ApiException ex) {
        return Mono.just(ResponseEntity
                .status(ex.getStatus())
                .body(ApiResponse.error(ex.getMessage())));
    }
```
*   `@RestControllerAdvice`: A powerful AOP (Aspect-Oriented Programming) interceptor. It wraps around every single Controller in the app.
*   `@ExceptionHandler(ApiException.class)`: If a developer throws an `ApiException`, this method catches it. It extracts the HTTP Status Code (e.g., 404) from the exception, formats it perfectly into the standardized `ApiResponse.error()` JSON block, and sends it to the frontend.

```java
    @ExceptionHandler(Exception.class)
    public Mono<ResponseEntity<ApiResponse<Void>>> handleGenericException(Exception ex) {
        log.error("Unhandled exception", ex);
        return Mono.just(ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("An unexpected error occurred")));
    }
}
```
*   **The Fallback**: If a developer forgets to handle a `NullPointerException` or a `DatabaseConnectionException`, it is caught here. It logs the full stack trace to the console for the backend devs to debug (`log.error`), but it **hides** the ugly stack trace from the frontend user, returning a clean 500 "unexpected error occurred" JSON payload to prevent leaking sensitive system information.
