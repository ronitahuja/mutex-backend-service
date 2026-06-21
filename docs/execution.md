# Java-Level Module Deep Dive: `execution`

This document provides the exact line-by-line, code-block style explanation of the **Execution** module. This module is the "sandbox judge"—it orchestrates spawning a temporary Docker container, injecting the candidate's code, executing various types of automated test cases against that code, and parsing the results to determine a pass/fail grade.

---

## 1. `ExecutionController.java`

Exposes the HTTP endpoint that triggers the test evaluation process.

```java
@RestController
@RequestMapping("/api/execution")
@RequiredArgsConstructor
@Slf4j
@SecurityRequirement(name = "Bearer Authentication")
@Tag(name = "Execution", description = "Test case execution")
public class ExecutionController {
    private final TestCaseExecutionService testCaseExecutionService;
```
*   Standard Spring MVC Controller annotations. Requires a Bearer token.

```java
    @PostMapping("/projects/{projectId}/run")
    @Operation(summary = "Run all test cases for a project")
    public Mono<ApiResponse<ExecutionResult>> runTests(
            @PathVariable String projectId,
            Authentication authentication) {
        log.info("Running tests for project {} by user {}", projectId, authentication.getName());
        return testCaseExecutionService.executeTests(projectId, authentication.getName())
                .map(result -> ApiResponse.success("Tests executed", result));
    }
}
```
*   `runTests()`: The single entrypoint for test execution. It takes the `projectId` (which in this context is actually the temporary `sessionId` of the candidate's workspace) and passes it directly to the service layer.

---

## 2. `TestCaseExecutionService.java`

The core orchestrator of the test evaluation engine.

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class TestCaseExecutionService {
    private final ProjectSessionRepository projectSessionRepository;
    private final DockerTerminalService dockerTerminalService;
    private final ObjectMapper objectMapper;
```
*   `ProjectSessionRepository`: Needed to fetch the candidate's current workspace metadata (like which image to use, what the test cases are).
*   `DockerTerminalService`: Used to spawn a temporary isolated container to run the tests.

```java
    public Mono<ExecutionResult> executeTests(String sessionId, String userId) {
        return projectSessionRepository.findById(sessionId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project Session not found")))
                .flatMap(session -> {
                    if (session.getTestCases() == null || session.getTestCases().isEmpty()) {
                        return Mono.just(ExecutionResult.builder() // ... default empty result ... .build());
                    }
```
*   `executeTests()`: First, it looks up the session.
*   If the project has literally no test cases defined, it short-circuits and immediately returns a dummy `ExecutionResult` with `totalTests=0` and `passedTests=0`.

```java
                    TestSuite suite = parseTestSuite(session.getTestCases());
                    if (suite == null || suite.getTests() == null || suite.getTests().isEmpty()) {
                        return Mono.just(ExecutionResult.builder() // ... default empty result ... .build());
                    }
```
*   `parseTestSuite()`: The `testCases` are stored as a raw `Map<String, Object>` in MongoDB. This method uses Jackson `ObjectMapper` to dynamically cast them into strongly-typed `TestCase` Java objects.

```java
                    String projectId = session.getProjectId();
                    String imageTag = (projectId != null && !projectId.isEmpty()) 
                            ? "mutex-template-" + projectId.toLowerCase() 
                            : "node:20-alpine";
                    long startTime = System.currentTimeMillis();
```
*   `imageTag`: Figures out which Docker image to boot. If this project was pre-compiled by a Recruiter/Admin, it uses the cached `mutex-template-{id}` image. Otherwise, it falls back to a default `node:20-alpine` image.

```java
                    return dockerTerminalService.createAndStartContainer(
                                    sessionId + "-test", userId, imageTag, session.getDockerFilePath(), session.getProjectS3Key())
```
*   Calls the Docker daemon to literally spin up a brand new, isolated Linux container specifically for testing. This ensures test runs are completely stateless and sandboxed from each other.

```java
                            .flatMap(containerSession ->
                                    startProjectInContainer(containerSession.getContainerId(), session)
```
*   Waits 3 seconds (inside `startProjectInContainer`) to give the container's internal web server (like Express.js or Spring Boot) time to boot up before we start bombarding it with HTTP tests.

```java
                                            .then(Flux.fromIterable(suite.getTests())
                                                    .concatMap(tc -> this.runTestCase(tc, containerSession.getContainerId()))
```
*   `Flux.fromIterable()`: Takes the list of test cases and processes them.
*   `concatMap()`: **Critically important!** Unlike `flatMap` which runs things in parallel, `concatMap` runs them sequentially (one after another). We don't want test cases interfering with each other's state inside the container.

```java
                                                    .collectList()
                                                    .flatMap((List<ExecutionResult.TestCaseResult> results) -> {
                                                        long elapsed = System.currentTimeMillis() - startTime;
                                                        int passed = (int) results.stream().filter(ExecutionResult.TestCaseResult::isPassed).count();
                                                        ExecutionResult result = ExecutionResult.builder()
                                                                // ... builds final summary ...
                                                                .build();
```
*   `collectList()`: Waits for all sequential tests to finish, then gathers their individual Pass/Fail results into a single list.
*   Calculates the total time taken and tallies the score (e.g., 4/5 passed).

```java
                                                        return dockerTerminalService.stopContainer(containerSession.getContainerId())
                                                                .then(dockerTerminalService.removeContainer(containerSession.getContainerId()))
                                                                .thenReturn(result);
                                                    })
```
*   **Cleanup**: Regardless of whether tests passed or failed, it strictly stops and deletes the temporary testing Docker container so we don't leak memory or disk space on the server.

```java
                                            )
                                            .onErrorResume(e -> {
                                                log.error("Execution error: ", e);
                                                return dockerTerminalService.stopContainer(containerSession.getContainerId())
                                                        .then(dockerTerminalService.removeContainer(containerSession.getContainerId()))
                                                        .then(Mono.error(e));
                                            })
                            );
                });
    }
```
*   `onErrorResume()`: If any catastrophic Java exception happens during execution, this catch-block ensures the Docker container is forcefully murdered before bubbling the error up to the user.

```java
    private Mono<ExecutionResult.TestCaseResult> runTestCase(TestCase testCase, String containerId) {
        long start = System.currentTimeMillis();
        String type = testCase.getType() != null ? testCase.getType() : "command";
        Mono<ExecutionResult.TestCaseResult> resultMono = switch (type.toLowerCase()) {
            case "http" -> runHttpTest(testCase, containerId);
            case "file_exists", "file exists" -> runFileExistsTest(testCase, containerId);
            case "command" -> runCommandTest(testCase, containerId);
            default -> Mono.just(ExecutionResult.TestCaseResult.builder() // ... mark as unknown and fail ... .build());
        };
```
*   `runTestCase()`: A routing switch statement. It supports three distinct types of tests:
*   1. `http`: Simulates an API call against the code.
*   2. `file_exists`: Checks if the candidate created a specific file.
*   3. `command`: Runs an arbitrary bash script (like `npm test`).

```java
        return resultMono.map(res -> {
            res.setPublic(testCase.isPublic());
            if (!testCase.isPublic()) {
                res.setTestName("Hidden Test Case");
                res.setMessage(res.isPassed() ? "Hidden test case passed" : "Hidden test case failed");
            }
            return res;
        });
    }
```
*   **Hidden Tests Logic**: If the recruiter marked a test case as `isPublic = false`, this interceptor masks the output. The candidate will only see "Hidden test case failed" instead of "Expected HTTP 200, got 500", preventing them from hardcoding answers to cheat the test.

```java
    private Mono<ExecutionResult.TestCaseResult> runHttpTest(TestCase testCase, String containerId) {
        // ... extracts method and url ...
        StringBuilder curlCmd = new StringBuilder("curl -s -w \"\\nHTTP_STATUS:%{http_code}\" -X ")
                .append(method).append(" ");
```
*   `runHttpTest()`: Instead of Java making an HTTP request to the container from the outside, it dynamically builds a `curl` bash command and executes it *inside* the container via Docker Exec.

```java
        Object rawBody = testCase.getBody();
        String bodyStr = rawBody instanceof String ? (String) rawBody : (rawBody != null ? rawBody.toString() : "");

        if (!bodyStr.trim().isEmpty()) {
            String safeBody = bodyStr.replace("'", "'\\''");
            curlCmd.append("-H 'Content-Type: application/json' -d '").append(safeBody).append("' ");
        }
        curlCmd.append("'").append(url).append("'");
```
*   If the test case has a JSON body, it meticulously escapes bash single quotes (`'\'`) so the JSON string doesn't break the `curl` syntax.

```java
        return dockerTerminalService.execCommand(containerId, curlCmd.toString())
                .map(output -> {
                    int statusIdx = output.lastIndexOf("HTTP_STATUS:");
                    if (statusIdx == -1) {
                        return ExecutionResult.TestCaseResult.builder() // ... fail with "Is the server running?" ...
                    }
```
*   Executes the `curl` command. Because we used `-w "\nHTTP_STATUS:%{http_code}"`, curl will print the response body followed by the status code.

```java
                    String body = output.substring(0, statusIdx);
                    String statusStr = output.substring(statusIdx + 12).trim();
                    int statusCode = 0;
                    try { statusCode = Integer.parseInt(statusStr); } catch (Exception ignored) {}

                    boolean statusOk = testCase.getExpectedStatus() == null || statusCode == testCase.getExpectedStatus();
                    boolean bodyOk = testCase.getExpectedBodyContains() == null || testCase.getExpectedBodyContains().trim().isEmpty() ||
                            body.contains(testCase.getExpectedBodyContains());

                    boolean passed = statusOk && bodyOk;
                    String msg = passed ? "Test passed" :
                            (!statusOk ? "Expected status " + testCase.getExpectedStatus() + " got " + statusCode : "Body mismatch. Got: " + body);
```
*   Splits the raw curl output into `body` and `statusCode`.
*   Checks if the status code matches what the recruiter expected.
*   Checks if the body text contains the substring the recruiter expected.
*   Marks the test as passed ONLY if both conditions are met.

```java
    private Mono<ExecutionResult.TestCaseResult> runFileExistsTest(TestCase testCase, String containerId) {
        long start = System.currentTimeMillis();
        String command = "test -f /workspace/" + testCase.getPath() + " && echo EXISTS || echo MISSING";
        return dockerTerminalService.execCommand(containerId, command)
                .map(output -> {
                    boolean passed = output.trim().contains("EXISTS");
                    // ... returns result ...
                });
    }
```
*   `runFileExistsTest()`: Executes a simple bash `test -f` command to see if a file path physically exists in the container's Linux filesystem.

```java
    private Mono<ExecutionResult.TestCaseResult> runCommandTest(TestCase testCase, String containerId) {
        long start = System.currentTimeMillis();
        String command = testCase.getCommand();
        // ... validation ...
        return dockerTerminalService.execCommand(containerId, command)
                .map(output -> {
                    boolean passed = testCase.getExpectedBodyContains() == null ||
                            testCase.getExpectedBodyContains().trim().isEmpty() ||
                            output.contains(testCase.getExpectedBodyContains());
                    // ... returns result ...
                });
    }
```
*   `runCommandTest()`: Executes the exact raw string provided by the recruiter (e.g., `python test.py`). It then checks if the standard output (`stdout`) contains the expected substring.

```java
    private TestSuite parseTestSuite(Map<String, Object> testCasesMap) {
        try {
            List<TestCase> tests = new ArrayList<>();
            for (Object obj : testCasesMap.values()) {
                TestCase tc = objectMapper.convertValue(obj, TestCase.class);
                tests.add(tc);
            }
            return TestSuite.builder().version("1.0").tests(tests).build();
        } catch (Exception e) {
            log.error("Failed to parse test suite: {}", e.getMessage());
            return null;
        }
    }
}
```
*   `parseTestSuite()`: Internal helper to convert the dynamic MongoDB JSON map into the structured Java List of `TestCase` objects.

---

## 3. DTOs and Models

### Models
*   **`ExecutionResult.java`**: Fields: `projectId`, `userId`, `totalTests`, `passedTests`, `failedTests`, `executionTimeMs`, `results` (List of `TestCaseResult`). Contains inner class `TestCaseResult` with fields: `testId`, `testName`, `passed`, `message`, `executionTimeMs`, `isPublic`.
*   **`TestCase.java`**: Defines the instructions for a single test. Fields: `id`, `name`, `type` (`http`, `file_exists`, `command`), `command`, `path`, `method`, `endpoint`, `body`, `expectedStatus`, `expectedBodyContains`, `isPublic`.
*   **`TestSuite.java`**: A wrapper containing `version` and `List<TestCase> tests`.
