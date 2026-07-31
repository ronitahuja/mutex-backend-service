package com.mutex.tenant.model;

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
@Document(collection = "tenant_settings")
public class TenantSettings {
    public static final String DEFAULT_THEME_COLOR = "#EA580C";

    @Id
    private String id;

    @Indexed(unique = true, sparse = true)
    private String subdomain;

    private String companyName;
    private String companyLogoKey;

    @Builder.Default
    private String themeColor = DEFAULT_THEME_COLOR;

    @Builder.Default
    @Field("number_of_admins")
    private int numberOfAdmins = 0;

    @Builder.Default
    @Field("is_tenant_active")
    private boolean tenantActive = false;

    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();

    private LocalDateTime activatedAt;

    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();
}
