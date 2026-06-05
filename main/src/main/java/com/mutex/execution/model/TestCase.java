package com.mutex.execution.model;

import lombok.*;
import java.util.Map;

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
