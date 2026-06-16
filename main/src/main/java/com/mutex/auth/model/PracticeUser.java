package com.mutex.auth.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "practice_users")
public class PracticeUser {
    @Builder.Default
    private int active = 1;
    @Id
    private String id;
    private String name;
    @Indexed(unique = true)
    private String email;
    private String passwordHash;
    private String college;
    private LocalDate dob;
    private Integer passoutYear;
    private String currentCompany;
    private String linkedinProfile;
    @Builder.Default
    private UserRole role = UserRole.PRACTICE;
    @Builder.Default
    private boolean emailVerified = false;
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();
}
