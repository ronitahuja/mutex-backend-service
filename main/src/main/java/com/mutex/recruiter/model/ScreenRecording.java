package com.mutex.recruiter.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "video_recordings")
@CompoundIndexes({
        @CompoundIndex(
                name = "tenant_recording_session_active_idx_v2",
                def = "{'tenantId': 1, 'projectSessionId': 1, 'active': 1}"),
        @CompoundIndex(
                name = "tenant_recording_project_candidate_started_idx_v2",
                def = "{'tenantId': 1, 'projectId': 1, 'candidateEmail': 1, 'active': 1, 'startedAt': -1}")
})
public class ScreenRecording {
    @Builder.Default
    private int active = 1;
    @Id
    private String id;
    private String tenantId;
    private String projectSessionId;
    private String recruiterId;
    private String projectId;
    private String candidateEmail;
    private String storageKey;
    @Builder.Default
    private String contentType = "video/webm";
    @Builder.Default
    private String status = "RECORDING"; // RECORDING, COMPLETED, FAILED
    @Builder.Default
    private LocalDateTime startedAt = LocalDateTime.now();
    private LocalDateTime completedAt;
    private long durationSeconds;
    private long totalSizeBytes;
}
