package com.mutex.execution.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mutex.common.exception.ApiException;
import com.mutex.execution.model.ExecutionResult;
import com.mutex.execution.model.TestCase;
import com.mutex.execution.model.TestSuite;
import com.mutex.project.model.Project;
import com.mutex.project.model.ProjectSession;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.project.repository.ProjectSessionRepository;
import com.mutex.project.service.CandidateProjectReadinessService;
import com.mutex.terminal.repository.TerminalSessionRepository;
import com.mutex.terminal.service.DockerTerminalService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class TestCaseExecutionService {
    private final ProjectSessionRepository projectSessionRepository;
    private final ProjectRepository projectRepository;
    private final TerminalSessionRepository terminalSessionRepository;
    private final DockerTerminalService dockerTerminalService;
    private final ObjectMapper objectMapper;
    private final CandidateProjectReadinessService candidateProjectReadinessService;

    public Mono<ExecutionResult> executeTests(String sessionId, String userId) {
        return executeTests(sessionId, userId, null);
    }

    public Mono<ExecutionResult> executeTests(
            String sessionId,
            String userId,
            String tenantId) {
        Mono<ProjectSession> sessionLookup = tenantId == null
                || tenantId.isBlank()
                ? projectSessionRepository.findById(sessionId)
                : projectSessionRepository.findByIdAndTenantId(
                        sessionId,
                        tenantId);
        return sessionLookup
                .switchIfEmpty(Mono.error(ApiException.notFound("Project Session not found")))
                .flatMap(session -> {
                    if (!"ACTIVE".equals(session.getStatus())
                            || session.getCandidateEmail() == null
                            || !session.getCandidateEmail().equalsIgnoreCase(
                                    userId)) {
                        return Mono.error(ApiException.forbidden(
                                "Access denied to this challenge session"));
                    }
                    if (session.getExpiresAt() == null
                            || !session.getExpiresAt().isAfter(LocalDateTime.now())) {
                        return Mono.error(ApiException.forbidden("Challenge time has ended"));
                    }
                    Mono<Project> projectLookup = tenantId == null
                            || tenantId.isBlank()
                            ? projectRepository.findById(
                                    session.getProjectId())
                            : projectRepository.findByIdAndTenantId(
                                    session.getProjectId(),
                                    tenantId);
                    return projectLookup
                            .switchIfEmpty(Mono.error(ApiException.notFound(
                                    "Challenge not found")))
                            .flatMap(candidateProjectReadinessService::requireReady)
                            .flatMap(readyProject -> executeProjectTests(
                                    sessionId,
                                    userId,
                                    readyProject));
                });
    }

    private Mono<ExecutionResult> executeProjectTests(
            String sessionId,
            String userId,
            Project project) {
        if (project.getTestCases() == null || project.getTestCases().isEmpty()) {
            return Mono.just(emptyResult(sessionId, userId));
        }

        TestSuite suite = parseTestSuite(project.getTestCases());
        if (suite == null || suite.getTests() == null || suite.getTests().isEmpty()) {
            return Mono.just(emptyResult(sessionId, userId));
        }

        long startTime = System.currentTimeMillis();
        Mono<com.mutex.terminal.model.TerminalSession> terminalLookup =
                project.getTenantId() == null
                        || project.getTenantId().isBlank()
                        ? terminalSessionRepository
                                .findFirstByProjectSessionIdAndStatusOrderByCreatedAtDesc(
                                        sessionId,
                                        "RUNNING")
                        : terminalSessionRepository
                                .findFirstByTenantIdAndProjectSessionIdAndStatusOrderByCreatedAtDesc(
                                        project.getTenantId(),
                                        sessionId,
                                        "RUNNING");
        return terminalLookup
                .switchIfEmpty(Mono.error(ApiException.conflict(
                        "Open the challenge terminal before running tests.")))
                .flatMap(containerSession ->
                        startProjectInContainer(containerSession.getContainerId())
                                .thenMany(Flux.fromIterable(suite.getTests())
                                        .concatMap(tc -> runTestCase(
                                                tc,
                                                containerSession.getContainerId())))
                                .collectList()
                                .map(results -> {
                                    long elapsed = System.currentTimeMillis() - startTime;
                                    int passed = (int) results.stream()
                                            .filter(ExecutionResult.TestCaseResult::isPassed)
                                            .count();
                                    return ExecutionResult.builder()
                                            .projectId(sessionId)
                                            .userId(userId)
                                            .results(results)
                                            .totalTests(results.size())
                                            .passedTests(passed)
                                            .failedTests(results.size() - passed)
                                            .executionTimeMs(elapsed)
                                            .build();
                                }))
                .doOnError(error -> log.error(
                        "Test execution failed: {}",
                        error.getMessage()));
    }

    private ExecutionResult emptyResult(String sessionId, String userId) {
        return ExecutionResult.builder()
                .projectId(sessionId)
                .userId(userId)
                .results(List.of())
                .totalTests(0)
                .passedTests(0)
                .failedTests(0)
                .executionTimeMs(0)
                .build();
    }

    private Mono<Void> startProjectInContainer(String containerId) {
        // The candidate workspace is already running and contains the candidate's edits.
        return Mono.empty();
    }

    private Mono<ExecutionResult.TestCaseResult> runTestCase(TestCase testCase, String containerId) {
        long start = System.currentTimeMillis();
        String type = testCase.getType() != null ? testCase.getType() : "command";
        Mono<ExecutionResult.TestCaseResult> resultMono = switch (type.toLowerCase()) {
            case "http" -> runHttpTest(testCase, containerId);
            case "file_exists", "file exists" -> runFileExistsTest(testCase, containerId);
            case "command" -> runCommandTest(testCase, containerId);
            default -> Mono.just(ExecutionResult.TestCaseResult.builder()
                    .testId(testCase.getId())
                    .testName(testCase.getName())
                    .passed(false)
                    .message("Unknown test type: " + type)
                    .executionTimeMs(System.currentTimeMillis() - start)
                    .build());
        };

        return resultMono.map(res -> {
            res.setPublic(testCase.isPublic());
            if (!testCase.isPublic()) {
                res.setTestName("Hidden Test Case");
                res.setMessage(res.isPassed() ? "Hidden test case passed" : "Hidden test case failed");
            }
            return res;
        });
    }

    private Mono<ExecutionResult.TestCaseResult> runHttpTest(TestCase testCase, String containerId) {
        long start = System.currentTimeMillis();
        String method = testCase.getMethod() != null ? testCase.getMethod() : "GET";
        String url = testCase.getEndpoint();
        
        // Append queryParams
        if (testCase.getQueryParams() != null && !testCase.getQueryParams().isEmpty()) {
            StringBuilder qs = new StringBuilder(url.contains("?") ? "&" : "?");
            for (com.mutex.execution.model.Param p : testCase.getQueryParams()) {
                qs.append(p.getKey()).append("=").append(p.getValue()).append("&");
            }
            url += qs.substring(0, qs.length() - 1);
        }

        // Build curl command to execute INSIDE the container
        StringBuilder curlCmd = new StringBuilder("curl -s -w \"\nHTTP_STATUS:%{http_code}\" -X ")
                .append(method).append(" ");
                
        // Append requestParams (as form data)
        if (testCase.getRequestParams() != null && !testCase.getRequestParams().isEmpty()) {
            for (com.mutex.execution.model.Param p : testCase.getRequestParams()) {
                curlCmd.append("-F '").append(p.getKey()).append("=").append(p.getValue().replace("'", "'\''")).append("' ");
            }
        }

        String payload = testCase.getPayload();
        if (payload != null && !payload.trim().isEmpty() && List.of("POST", "PUT", "PATCH").contains(method.toUpperCase())) {
            String safeBody = payload.replace("'", "'\''");
            String contentType = "application/json".equals(testCase.getPayloadType()) || "json".equals(testCase.getPayloadType()) ? "application/json" : "text/plain";
            curlCmd.append("-H 'Content-Type: ").append(contentType).append("' -d '").append(safeBody).append("' ");
        }
        curlCmd.append("'").append(url).append("'");

        return dockerTerminalService.execCommand(containerId, curlCmd.toString())
                .map(output -> {
                    int statusIdx = output.lastIndexOf("HTTP_STATUS:");
                    if (statusIdx == -1) {
                        return ExecutionResult.TestCaseResult.builder()
                                .testId(testCase.getId())
                                .testName(testCase.getName())
                                .passed(false)
                                .message("Failed to execute request or connect to server inside container. (Is the server running?)")
                                .executionTimeMs(System.currentTimeMillis() - start)
                                .build();
                    }

                    String body = output.substring(0, statusIdx);
                    String statusStr = output.substring(statusIdx + 12).trim();
                    int statusCode = 0;
                    try {
                        statusCode = Integer.parseInt(statusStr);
                    } catch (Exception ignored) {
                    }

                    boolean statusOk = testCase.getExpectedStatus() == null || statusCode == testCase.getExpectedStatus();
                    
                    String expected = testCase.getExpectedOutput() != null && !testCase.getExpectedOutput().trim().isEmpty() ? testCase.getExpectedOutput().trim() : 
                                     (testCase.getExpectedBodyContains() != null ? testCase.getExpectedBodyContains().trim() : "");
                                     
                    boolean bodyOk = true;
                    if (!expected.isEmpty()) {
                        if ("exact".equals(testCase.getExpectedOutputMatchType())) {
                            bodyOk = body.trim().equals(expected);
                        } else {
                            bodyOk = body.contains(expected);
                        }
                    }

                    boolean passed = statusOk && bodyOk;
                    String msg = passed ? "Test passed" :
                            (!statusOk ? "Expected status " + testCase.getExpectedStatus() + " got " + statusCode : "Body mismatch. Got: " + body);

                    return ExecutionResult.TestCaseResult.builder()
                            .testId(testCase.getId())
                            .testName(testCase.getName())
                            .passed(passed)
                            .message(msg)
                            .executionTimeMs(System.currentTimeMillis() - start)
                            .build();
                })
                .onErrorReturn(ExecutionResult.TestCaseResult.builder()
                        .testId(testCase.getId())
                        .testName(testCase.getName())
                        .passed(false)
                        .message("HTTP request execution failed entirely.")
                        .executionTimeMs(System.currentTimeMillis() - start)
                        .build());
    }

    private Mono<ExecutionResult.TestCaseResult> runFileExistsTest(TestCase testCase, String containerId) {
        long start = System.currentTimeMillis();
        String command = "test -f /workspace/" + testCase.getPath() + " && echo EXISTS || echo MISSING";
        return dockerTerminalService.execCommand(containerId, command)
                .map(output -> {
                    boolean passed = output.trim().contains("EXISTS");
                    return ExecutionResult.TestCaseResult.builder()
                            .testId(testCase.getId())
                            .testName(testCase.getName())
                            .passed(passed)
                            .message(passed ? "File exists" : "File not found: " + testCase.getPath())
                            .executionTimeMs(System.currentTimeMillis() - start)
                            .build();
                });
    }

    private Mono<ExecutionResult.TestCaseResult> runCommandTest(TestCase testCase, String containerId) {
        long start = System.currentTimeMillis();
        String command = testCase.getCommand();
        if (command == null || command.isEmpty()) {
            return Mono.just(ExecutionResult.TestCaseResult.builder()
                    .testId(testCase.getId())
                    .testName(testCase.getName())
                    .passed(false)
                    .message("No command specified")
                    .executionTimeMs(0L)
                    .build());
        }
        return dockerTerminalService.execCommand(containerId, command)
                .map(output -> {
                    boolean passed = testCase.getExpectedBodyContains() == null ||
                            testCase.getExpectedBodyContains().trim().isEmpty() ||
                            output.contains(testCase.getExpectedBodyContains());
                    return ExecutionResult.TestCaseResult.builder()
                            .testId(testCase.getId())
                            .testName(testCase.getName())
                            .passed(passed)
                            .message(passed ? "Command output matched" : "Output did not match expected: " + testCase.getExpectedBodyContains() + "\nOutput:\n" + output)
                            .executionTimeMs(System.currentTimeMillis() - start)
                            .build();
                });
    }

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
