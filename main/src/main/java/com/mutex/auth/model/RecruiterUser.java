package com.mutex.auth.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "recruiter_users")
public class RecruiterUser {
    @Builder.Default
    private int active = 1;
    @Id
    private String id;
    private String name;
    @Indexed(unique = true)
    private String companyEmail;
    private String passwordHash;
    private String companyName;
    private String companyWebsite;
    private String tenantId;
    @Builder.Default
    private UserRole role = UserRole.RECRUITER;
    @Builder.Default
    private boolean emailVerified = false;
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();
}
