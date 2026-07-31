package com.mutex.auth.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "recruiter_users")
@CompoundIndex(
        name = "uq_recruiter_tenant_email_v2",
        def = "{'tenantId': 1, 'companyEmail': 1}",
        unique = true)
public class RecruiterUser {
    public static final String SYSTEM_CREATOR = "SYSTEM";

    @Builder.Default
    private int active = 1;
    @Id
    private String id;
    private String name;
    private String companyEmail;
    private String passwordHash;
    private String companyWebsite;
    @Indexed
    private String tenantId;
    @Builder.Default
    private String createdBy = SYSTEM_CREATOR;
    @Builder.Default
    private UserRole role = UserRole.RECRUITER;
    @Builder.Default
    @Field("email_verified")
    private boolean emailVerified = false;

    @Builder.Default
    @Field("phone_verified")
    private boolean phoneVerified = false;

    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();
}
