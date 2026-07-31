package com.mutex.ai.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "chat_sessions")
@CompoundIndex(
        name = "tenant_chat_owner_updated_idx_v2",
        def = "{'tenantId': 1, 'projectSessionId': 1, 'candidateEmail': 1, 'active': 1, 'updatedAt': -1}")
public class ChatSession {
    @Builder.Default
    private int active = 1;
    @Id
    private String id;
    private String tenantId;
    private String projectSessionId;
    private String candidateEmail;
    @Builder.Default
    private String title = "New chat";
    private String llmOptionId;
    @Builder.Default
    private List<ChatMessage> messages = new ArrayList<>();
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();
}
