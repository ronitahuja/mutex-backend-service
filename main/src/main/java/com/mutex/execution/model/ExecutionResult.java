package com.mutex.execution.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExecutionResult {
    private String projectId;
    private String userId;
    private List<TestCaseResult> results;
    private int totalTests;
    private int passedTests;
    private int failedTests;
    private long executionTimeMs;
    @Builder.Default
    private boolean isPublic = true;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TestCaseResult {
        private String testId;
        private String testName;
        private boolean passed;
        private String message;
        private long executionTimeMs;
        @Builder.Default
        private boolean isPublic = true;
    }
}
