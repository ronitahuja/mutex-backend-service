package com.mutex.project.model;

import lombok.*;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "templates")
public class Template {
    @Id
    private String id;
    private String name;
    private String description;
    private String readme;
    private String difficulty; // EASY, MEDIUM, HARD
    private List<String> tags; // ["frontend", "react", "javascript"]
    private String language;
    private String category; // frontend, backend, fullstack
    private String s3Key; // AWS S3 key for the uploaded zip file
    private Map<String, Object> testCases; // JSON test cases
    private String dockerImage; // e.g. node:20-alpine
    private String startCommand; // e.g. npm start
    private int estimatedMinutes;
    @Builder.Default
    @com.fasterxml.jackson.annotation.JsonProperty("active")
    private boolean isActive = true;
    private String thumbnailUrl;
    private int order; // for display ordering
}

