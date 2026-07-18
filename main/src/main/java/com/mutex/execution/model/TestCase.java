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
public class TestCase {
    private String id;
    private String name;
    private String type; // http, file_exists, command
    private String method;
    private String endpoint;
    private String payloadType;
    private String payload;
    private String expectedOutputType;
    private String expectedOutputMatchType;
    private String expectedOutput;
    private List<Param> queryParams;
    private List<Param> requestParams;

    private Object body;
    private Integer expectedStatus;
    private String expectedBodyContains;
    private String path; // for file_exists
    private String command; // for command type
    private Integer expectedExitCode;
    @Builder.Default
    private boolean isPublic = true;
    private Integer timeoutSeconds;
}
