# Java-Level Module Deep Dive: `execution`

The **Execution** module is responsible for the automated testing framework of the platform. When a candidate clicks "Submit" or "Run Tests," this module connects to their isolated Docker container, executes predefined Recruiter test cases against their live code, and scores them.

---

## `ExecutionService.java` (The Test Runner)

This is the only service in the module. It orchestrates reading the test definitions, executing them sequentially inside Docker, and tallying the results.

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class ExecutionService {
    private final TerminalSessionRepository terminalSessionRepository;
    private final ProjectRepository projectRepository;
    private final DockerTerminalService dockerTerminalService;
    private final ObjectMapper objectMapper;
```
*   `TerminalSessionRepository`: Finds the exact Docker Container ID mapped to the candidate's session.
*   `ProjectRepository`: Retrieves the Recruiter's original project template (which holds the JSON configuration of all the test cases).
*   `DockerTerminalService`: Provides the `.execCommand()` utility to run raw bash inside the candidate's container.

### The Entry Point (`executeTests`)

```java
    public Mono<ExecutionResult> executeTests(String sessionId, ProjectSession session) {
        return terminalSessionRepository.findFirstBySessionIdAndStatusOrderByCreatedAtDesc(sessionId, "RUNNING")
                .switchIfEmpty(Mono.error(ApiException.notFound("No active terminal found for this session")))
                .flatMap(ts -> projectRepository.findById(session.getProjectId())
                        .flatMap(project -> {
                            TestSuite suite = parseTestSuite(project.getTestCases());
                            if (suite == null || suite.getTests().isEmpty()) {
                                return Mono.just(ExecutionResult.builder().passed(true).message("No tests found").build());
                            }
```
*   We first locate the `TerminalSession` (`ts`) to get the `containerId`.
*   We then fetch the parent `Project` to retrieve the `testCases` `Map<String, Object>`.
*   `parseTestSuite()` uses Jackson (`ObjectMapper`) to convert the raw JSON map stored in MongoDB into a strongly-typed List of `TestCase` Java objects.

```java
                            return startProjectInContainer(ts.getContainerId(), session)
                                    .then(Flux.fromIterable(suite.getTests())
                                            .flatMapSequential(test -> runTestCase(test, ts.getContainerId()))
                                            .collectList()
                                            .map(results -> {
                                                boolean allPassed = results.stream().allMatch(ExecutionResult.TestCaseResult::isPassed);
                                                long totalTime = results.stream().mapToLong(ExecutionResult.TestCaseResult::getExecutionTimeMs).sum();
                                                return ExecutionResult.builder()
                                                        .passed(allPassed)
                                                        .message(allPassed ? "All tests passed!" : "Some tests failed")
                                                        .executionTimeMs(totalTime)
                                                        .testResults(results)
                                                        .build();
                                            }));
                        }));
    }
```
*   `startProjectInContainer()`: Delays execution by 3 seconds. **Why?** Some frameworks (like Spring Boot or React) take a few seconds to spin up inside the container. If we run tests instantly, the HTTP calls will fail with `Connection Refused`.
*   `Flux.fromIterable(suite.getTests())`: Converts the Java List into a Reactive stream.
*   `.flatMapSequential()`: **Crucial**. We want to run the tests one by one, in order. `flatMap` would run them all in parallel, which might overwhelm the container's CPU. `flatMapSequential` enforces synchronous order while remaining non-blocking on the Java thread.

### The Test Dispatcher (`runTestCase`)

```java
    private Mono<ExecutionResult.TestCaseResult> runTestCase(TestCase testCase, String containerId) {
        long start = System.currentTimeMillis();
        String type = testCase.getType() != null ? testCase.getType() : "command";
        
        Mono<ExecutionResult.TestCaseResult> resultMono = switch (type.toLowerCase()) {
            case "http" -> runHttpTest(testCase, containerId);
            case "file_exists", "file exists" -> runFileExistsTest(testCase, containerId);
            case "command" -> runCommandTest(testCase, containerId);
            default -> Mono.just(...);
        };
```
*   The module supports three distinct types of tests. A switch expression routes the execution to the appropriate helper method.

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
*   **Security feature**: If a Recruiter marked a test case as `isPublic = false`, we intercept the final result object. We overwrite the `testName` and `message` so the frontend candidate cannot see the internal logs or expected answers of the hidden test.

### Test Type 1: HTTP Tests (`runHttpTest`)

Tests if the candidate successfully built a web API.

```java
    private Mono<ExecutionResult.TestCaseResult> runHttpTest(TestCase testCase, String containerId) {
        // ...
        StringBuilder curlCmd = new StringBuilder("curl -s -w \"\\nHTTP_STATUS:%{http_code}\" -X ")
                .append(method).append(" ");

        if (!bodyStr.trim().isEmpty()) {
            String safeBody = bodyStr.replace("'", "'\\''");
            curlCmd.append("-H 'Content-Type: application/json' -d '").append(safeBody).append("' ");
        }
        curlCmd.append("'").append(url).append("'");
```
*   We dynamically construct a raw bash `curl` command.
*   `-w "\nHTTP_STATUS:%{http_code}"`: A brilliant hack. Standard `curl` only returns the response body. We tell it to explicitly append the HTTP status code (e.g., 200, 404) on a new line at the very end of the output, so Java can parse it.
*   `safeBody`: We escape single quotes so hackers (or candidates) cannot break out of the bash string and inject malicious bash commands.

```java
        return dockerTerminalService.execCommand(containerId, curlCmd.toString())
                .map(output -> {
                    int statusIdx = output.lastIndexOf("HTTP_STATUS:");
                    String body = output.substring(0, statusIdx);
                    String statusStr = output.substring(statusIdx + 12).trim();
                    // ... parsing logic ...
                    boolean statusOk = testCase.getExpectedStatus() == null || statusCode == testCase.getExpectedStatus();
                    boolean bodyOk = testCase.getExpectedBodyContains() == null || body.contains(testCase.getExpectedBodyContains());
                    
                    return ExecutionResult.TestCaseResult.builder().passed(statusOk && bodyOk).build();
                });
    }
```
*   We use the `dockerTerminalService` to execute the curl inside the candidate's container.
*   We split the output string at `HTTP_STATUS:` to isolate the body and the code.
*   We check if the status matches the Recruiter's expectations, and if the body contains the expected substring.

### Test Type 2 & 3: File Checks & Commands

```java
    private Mono<ExecutionResult.TestCaseResult> runFileExistsTest(TestCase testCase, String containerId) {
        String command = "test -f /workspace/" + testCase.getPath() + " && echo EXISTS || echo MISSING";
        return dockerTerminalService.execCommand(containerId, command)
                .map(output -> {
                    boolean passed = output.trim().contains("EXISTS");
                    // ...
```
*   Uses standard Linux `test -f` to verify if a candidate created a specific file (e.g., `index.html`).

```java
    private Mono<ExecutionResult.TestCaseResult> runCommandTest(TestCase testCase, String containerId) {
        return dockerTerminalService.execCommand(containerId, testCase.getCommand())
                .map(output -> {
                    boolean passed = output.contains(testCase.getExpectedBodyContains());
                    // ...
```
*   Allows the recruiter to run ANY arbitrary bash command (e.g., `npm test`, `python script.py`) and simply checks if the expected output is printed to the console.
