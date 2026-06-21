package com.mutex.project.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "project_sessions")
public class ProjectSession {
    @Builder.Default
    private int active = 1;
    @Id
    private String id;
    private String userId; // practice user or recruiter
    private String userRole; // PRACTICE or RECRUITER
    private String projectId; // null if empty project
    private String name;
    private String description;
    private String projectS3Key; // AWS S3 key for the project's base code (from template)
    private Map<String, Object> testCases;
    @Builder.Default
    private String dockerFilePath = "Dockerfile";
    @Builder.Default
    private String status = "ACTIVE"; // ACTIVE, SUBMITTED, COMPLETED
    
    private java.util.List<LlmOption> llmOptions;
    
    @Builder.Default
    private long elapsedSeconds = 0; // timer
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();
    private LocalDateTime submittedAt;
}
