package com.mutex.recruiter.service;

import com.mutex.common.exception.ApiException;
import com.mutex.recruiter.model.ScreenRecording;
import com.mutex.recruiter.repository.ScreenRecordingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class ScreenRecordingService {
    private final ScreenRecordingRepository screenRecordingRepository;

    public Mono<Map<String, String>> generateUploadUrl(String projectId, String userEmail, String chunkId) {
        String s3Key = "recordings/" + projectId + "/" + userEmail + "/" + chunkId + ".webm";
        // Point to a local backend endpoint that will handle the multipart upload
        String url = "/api/recruiter/recordings/upload/" + chunkId;
        return Mono.just(Map.of("uploadUrl", url, "s3Key", s3Key));
    }

    public Mono<Map<String, String>> generateViewUrl(String s3Key) {
        // Point to a local backend endpoint that will serve the recording
        String url = "/api/recruiter/recordings/view?key=" + s3Key;
        return Mono.just(Map.of("viewUrl", url, "s3Key", s3Key));
    }

    public Mono<ScreenRecording> completeRecording(String projectId, String userEmail) {
        return screenRecordingRepository
            .findByRecruiterProjectIdAndUserEmailAndStatus(projectId, userEmail, "RECORDING")
            .switchIfEmpty(Mono.error(ApiException.notFound("Active recording not found")))
            .flatMap(recording -> {
                recording.setStatus("COMPLETED");
                recording.setCompletedAt(LocalDateTime.now());
                if (recording.getStartedAt() != null) {
                    recording.setDurationSeconds(
                        java.time.Duration.between(recording.getStartedAt(), recording.getCompletedAt()).getSeconds()
                    );
                }
                return screenRecordingRepository.save(recording);
            });
    }
}
