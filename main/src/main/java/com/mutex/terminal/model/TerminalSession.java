package com.mutex.terminal.model;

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
@Document(collection = "terminal_sessions")
public class TerminalSession {
    @Builder.Default
    private int active = 1;
    @Id
    private String id;
    private String sessionId;
    private String userId;
    private String containerId;
    private String containerName;
    @Builder.Default
    private String status = "RUNNING"; // RUNNING, STOPPED, ERROR
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
    @Builder.Default
    private LocalDateTime lastActivityAt = LocalDateTime.now();
}
