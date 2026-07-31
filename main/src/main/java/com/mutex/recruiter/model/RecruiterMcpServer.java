package com.mutex.recruiter.model;

import com.mutex.recruiter.dto.McpToolDto;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "recruiter_mcp_servers")
@CompoundIndex(
        name = "tenant_owner_mcp_label_active_idx",
        def = "{'tenantId': 1, 'ownerId': 1, 'normalizedLabel': 1, 'active': 1}")
public class RecruiterMcpServer {
    @Builder.Default
    private int active = 1;
    @Id
    private String id;
    private String tenantId;
    private String ownerId;
    private String serverLabel;
    private String normalizedLabel;
    @Builder.Default
    private String transport = "stdio";
    private String command;
    private List<String> args;
    private List<String> environmentVariables;
    private List<McpToolDto> tools;
    @ToString.Exclude
    private String encryptedMcpConfig;
    private LocalDateTime verifiedAt;
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();
}
