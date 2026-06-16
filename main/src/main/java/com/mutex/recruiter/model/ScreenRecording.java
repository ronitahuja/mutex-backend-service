package com.mutex.recruiter.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "video_recordings")
public class ScreenRecording {
    @Builder.Default
    private int active = 1;
    @Id
    private String id;
    private String recruiterId;
    private String recruiterProjectId;
    private String userEmail;
    private List<String> s3ChunkKeys;
    @Builder.Default
    private String status = "RECORDING"; // RECORDING, COMPLETED
    @Builder.Default
    private LocalDateTime startedAt = LocalDateTime.now();
    private LocalDateTime completedAt;
    private long durationSeconds;
    private long totalSizeBytes;
}
