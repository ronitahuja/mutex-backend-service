package com.mutex.execution.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mutex.common.exception.ApiException;
import com.mutex.execution.model.ExecutionResult;
import com.mutex.execution.model.TestCase;
import com.mutex.execution.model.TestSuite;
import com.mutex.project.model.Project;
import com.mutex.project.repository.ProjectRepository;
import com.mutex.terminal.service.DockerTerminalService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class TestCaseExecutionService {
    private final ProjectRepository projectRepository;
    private final DockerTerminalService dockerTerminalService;
    private final ObjectMapper objectMapper;

    public Mono<ExecutionResult> executeTests(String projectId, String userId) {
        return projectRepository.findById(projectId)
            .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
            .flatMap(project -> {
                if (project.getTestCases() == null || project.getTestCases().isEmpty()) {
                    return Mono.just(ExecutionResult.builder()
                        .projectId(projectId)
                        .userId(userId)
                        .results(List.of())
                        .totalTests(0)
                        .passedTests(0)
                        .failedTests(0)
                        .executionTimeMs(0)
                        .build());
                }

                TestSuite suite = parseTestSuite(project.getTestCases());
                if (suite == null || suite.getTests() == null || suite.getTests().isEmpty()) {
                    return Mono.just(ExecutionResult.builder()
                        .projectId(projectId)
                        .userId(userId)
                        .results(List.of())
                        .totalTests(0)
                        .passedTests(0)
                        .failedTests(0)
                        .executionTimeMs(0)
                        .build());
                }

                long startTime = System.currentTimeMillis();
                return dockerTerminalService.createAndStartContainer(
                        projectId + "-test", userId, project.getDockerImage(), project.getS3Key())
                    .flatMap(session ->
                        startProjectInContainer(session.getContainerId(), project)
                            .then(Flux.fromIterable(suite.getTests())
                                // Execute tests sequentially
                                .concatMap(tc -> runTestCase(tc, session.getContainerId()))
                                .collectList()
                                .flatMap(results -> {
                                    long elapsed = System.currentTimeMillis() - startTime;
                                    int passed = (int) results.stream().filter(ExecutionResult.TestCaseResult::isPassed).count();
                                    ExecutionResult result = ExecutionResult.builder()
                                        .projectId(projectId)
                                        .userId(userId)
                                        .results(results)
                                        .totalTests(results.size())
                                        .passedTests(passed)
                                        .failedTests(results.size() - passed)
                                        .executionTimeMs(elapsed)
                                        .build();
                                    return dockerTerminalService.stopContainer(session.getContainerId())
                                        .then(dockerTerminalService.removeContainer(session.getContainerId()))
                                        .thenReturn(result);
                                })
                            )
                            // Make sure container is cleaned up even if error occurs
                            .onErrorResume(e -> {
                                log.error("Execution error: ", e);
                                return dockerTerminalService.stopContainer(session.getContainerId())
                                        .then(dockerTerminalService.removeContainer(session.getContainerId()))
                                        .then(Mono.error(e));
                            })
                    );
            });
    }

    private Mono<Void> startProjectInContainer(String containerId, Project project) {
        if (project.getStartCommand() == null || project.getStartCommand().isEmpty()) {
            return Mono.empty();
        }
        // Run command in background and wait a bit for server to spin up
        return dockerTerminalService.execCommand(containerId, project.getStartCommand() + " &")
            .then(Mono.delay(Duration.ofSeconds(3)))
            .then();
    }

    private Mono<ExecutionResult.TestCaseResult> runTestCase(TestCase testCase, String containerId) {
        long start = System.currentTimeMillis();
        String type = testCase.getType() != null ? testCase.getType() : "command";
        return switch (type.toLowerCase()) {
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
    }

    private Mono<ExecutionResult.TestCaseResult> runHttpTest(TestCase testCase, String containerId) {
        long start = System.currentTimeMillis();
        String method = testCase.getMethod() != null ? testCase.getMethod() : "GET";
        String url = testCase.getEndpoint();
        
        // Build curl command to execute INSIDE the container
        StringBuilder curlCmd = new StringBuilder("curl -s -w \"\\nHTTP_STATUS:%{http_code}\" -X ")
            .append(method).append(" ");
            
        Object rawBody = testCase.getBody();
        String bodyStr = rawBody instanceof String ? (String) rawBody : (rawBody != null ? rawBody.toString() : "");

        if (!bodyStr.trim().isEmpty()) {
            // Escape single quotes for bash
            String safeBody = bodyStr.replace("'", "'\\''");
            curlCmd.append("-H 'Content-Type: application/json' -d '").append(safeBody).append("' ");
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
                } catch(Exception ignored) {}

                boolean statusOk = testCase.getExpectedStatus() == null || statusCode == testCase.getExpectedStatus();
                boolean bodyOk = testCase.getExpectedBodyContains() == null || testCase.getExpectedBodyContains().trim().isEmpty() || 
                                 body.contains(testCase.getExpectedBodyContains());
                                 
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
