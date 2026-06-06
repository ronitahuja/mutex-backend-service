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
        String safeEmail = userEmail.replace("@", "_at_").replace(".", "_");
        String s3Key = "recordings/" + projectId + "/" + safeEmail + "/" + chunkId + ".webm";
        // The frontend will POST to this URL with the webm blob as multipart
        String url = "/api/recruiter/recordings/upload?projectId=" + projectId
                + "&userEmail=" + userEmail + "&chunkId=" + chunkId;
        return Mono.just(Map.of("uploadUrl", url, "s3Key", s3Key));
    }

    public Mono<Map<String, String>> generateViewUrl(String s3Key) {
        // The frontend will GET this URL to stream the video
        String url = "/api/recruiter/recordings/view?key=" + java.net.URLEncoder.encode(s3Key, java.nio.charset.StandardCharsets.UTF_8);
        return Mono.just(Map.of("url", url, "s3Key", s3Key));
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
