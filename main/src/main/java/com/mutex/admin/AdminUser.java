package com.mutex.admin;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "admin_users")
public class AdminUser {
    public static final String SYSTEM_CREATOR = "SYSTEM";

    @Builder.Default
    private int active = 1;
    @Id
    private String id;

    @Indexed(unique = true)
    private String email;

    private String passwordHash;
    private String name;

    @Builder.Default
    @Field("email_verified")
    private boolean emailVerified = false;

    @Builder.Default
    @Field("phone_verified")
    private boolean phoneVerified = false;

    @Builder.Default
    private String createdBy = SYSTEM_CREATOR;

    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
}
