package com.mutex.project.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "projects")
public class Project {
    @Builder.Default
    private int active = 1;
    @Id
    private String id;

    // Ownership and Visibility
    @Builder.Default
    private boolean isPublic = true; // true for Admin templates, false for Recruiter projects
    private String ownerId; // null for Admin, recruiterId for Recruiters

    @Builder.Default
    private String indexingStatus = "NONE";

    // Core details
    private String name;
    private String description;
    private String readme;
    private String difficulty; // EASY, MEDIUM, HARD
    private List<String> tags; // ["frontend", "react", "javascript"]
    private List<String> languages; // ["JavaScript", "Python"]
    private String category; // frontend, backend, fullstack
    private String projectS3Key; // AWS S3 key for the uploaded zip file

    // Execution details
    private Map<String, Object> testCases; // JSON test cases
    @Builder.Default
    private String dockerFilePath = "Dockerfile"; // Path to Dockerfile within the zip
    private int estimatedMinutes;
    
    // LLM Configurations
    private List<LlmOption> llmOptions;

    // Metadata
    @Builder.Default
    private String status = "ACTIVE"; // DRAFT, ACTIVE, ARCHIVED (primarily for recruiters)
    private String thumbnailUrl;
    private int order; // for display ordering

    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();
}
