package com.mutex.recruiter.model;

import com.mutex.project.model.ProjectFile;
import lombok.*;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Document;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "recruiter_projects")
public class RecruiterProject {
    @Id
    private String id;
    private String recruiterId;
    private String name;
    private String description;
    private String templateId; // if created from template
    private String readme;
    private String difficulty; // EASY, MEDIUM, HARD
    private List<String> tags;
    private String language;
    private String category;
    private String s3Key;
    private int estimatedMinutes;
    private Map<String, Object> testCases;
    private String dockerImage;
    private String startCommand;
    @Builder.Default
    private String status = "DRAFT"; // DRAFT, ACTIVE, ARCHIVED
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();
}
