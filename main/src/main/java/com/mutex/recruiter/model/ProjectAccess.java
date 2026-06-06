package com.mutex.recruiter.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "project_access")
public class ProjectAccess {
    @Id
    private String id;
    private String recruiterProjectId;
    private String userEmail; // candidate email
    @Builder.Default
    private boolean otpVerified = false;
    @Builder.Default
    private boolean active = true;
    @Builder.Default
    private LocalDateTime grantedAt = LocalDateTime.now();
    private LocalDateTime startedAt; // null until first successful OTP login
    private LocalDateTime lastAccessedAt;
}
