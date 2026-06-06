package com.mutex.recruiter.dto;

import jakarta.validation.constraints.NotBlank;

public record RecordingChunkRequest(
        @NotBlank String recruiterProjectId,
        @NotBlank String userEmail,
        @NotBlank String chunkKey,
        long chunkSizeBytes
) {
}
