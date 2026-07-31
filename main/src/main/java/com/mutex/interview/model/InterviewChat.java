package com.mutex.interview.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "interview_chats")
@org.springframework.data.mongodb.core.index.CompoundIndexes({
        @CompoundIndex(
                name = "tenant_chat_notification_cursor_idx_v2",
                def = "{'tenantId': 1, 'active': 1, 'sender': 1, 'timestamp': 1, '_id': 1}"),
        @CompoundIndex(
                name = "interview_chat_tenant_pair_idx",
                def = "{'tenantId': 1, 'projectId': 1, 'candidateEmail': 1, 'active': 1, 'timestamp': -1}")
})
public class InterviewChat {
    @Builder.Default
    private int active = 1;

    @Id
    private String id;

    private String tenantId;
    private String projectId; // Recruiter's project ID
    private String candidateEmail;

    private Sender sender;
    private String message;
    private Instant timestamp;

    public enum Sender {
        RECRUITER,
        CANDIDATE
    }
}
