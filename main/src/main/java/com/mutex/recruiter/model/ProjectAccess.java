package com.mutex.recruiter.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "project_access")
@CompoundIndex(
        name = "project_access_tenant_project_candidate_idx",
        def = "{'tenantId': 1, 'projectId': 1, 'candidateEmail': 1, 'active': 1, 'grantedAt': -1}")
public class ProjectAccess {
    @Builder.Default
    private int active = 1;
    @Id
    private String id;
    @Indexed
    private String tenantId;
    private String projectId;
    private String candidateEmail;
    @Builder.Default
    private boolean otpVerified = false;
    @Builder.Default
    private LocalDateTime grantedAt = LocalDateTime.now();
    private InvitationDeliveryStatus invitationStatus;
    private LocalDateTime invitationLastAttemptedAt;
    private LocalDateTime invitationSentAt;
    @JsonIgnore
    @ToString.Exclude
    @Indexed(unique = true, sparse = true)
    private String invitationTokenHash;
    private LocalDateTime startedAt; // null until first successful OTP login
    private LocalDateTime lastAccessedAt;
}
