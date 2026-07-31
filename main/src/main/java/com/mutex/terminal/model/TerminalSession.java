package com.mutex.terminal.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "terminal_sessions")
@CompoundIndex(
        name = "terminal_session_tenant_project_session_idx",
        def = "{'tenantId': 1, 'projectSessionId': 1, 'active': 1, 'createdAt': -1}")
public class TerminalSession {
    @Builder.Default
    private int active = 1;
    @Id
    private String id;
    private String tenantId;
    private String projectSessionId;
    private String candidateEmail;
    private String containerId;
    private String containerName;
    private String projectImageId;
    private String imageReference;
    @Builder.Default
    private String status = "RUNNING"; // RUNNING, STOPPED, ERROR
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime expiresAt;
}
