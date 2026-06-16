package com.mutex.recruiter.service;

import com.mutex.common.exception.ApiException;
import com.mutex.recruiter.model.ScreenRecording;
import com.mutex.recruiter.repository.ScreenRecordingRepository;
import com.mutex.project.repository.ProjectRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class ScreenRecordingService {
    private final ScreenRecordingRepository screenRecordingRepository;
    private final ProjectRepository projectRepository;

    public Mono<Map<String, String>> generateUploadUrl(String projectId, String userEmail, String chunkId) {
        String safeEmail = userEmail.replace("@", "_at_").replace(".", "_");
        String recordingS3Key = "recordings/" + projectId + "/" + safeEmail + "/" + chunkId + ".webm";
        String url = "/api/recruiter/recordings/upload?projectId=" + projectId
                + "&userEmail=" + userEmail + "&chunkId=" + chunkId;
        return Mono.just(Map.of("uploadUrl", url, "recordingS3Key", recordingS3Key));
    }

    public Mono<Map<String, String>> generateViewUrl(String recordingS3Key) {
        String url = "/api/recruiter/recordings/view?key=" + java.net.URLEncoder.encode(recordingS3Key, java.nio.charset.StandardCharsets.UTF_8);
        return Mono.just(Map.of("url", url, "recordingS3Key", recordingS3Key));
    }

    public Mono<Void> saveChunkMetadata(String projectId, String userEmail, String recordingS3Key, long chunkSizeBytes) {
        return projectRepository.findById(projectId)
                .switchIfEmpty(Mono.error(ApiException.notFound("Project not found")))
                .flatMap(project -> {
                    String recruiterId = project.getOwnerId();
                    return screenRecordingRepository.findByRecruiterProjectIdAndUserEmailAndStatus(projectId, userEmail, "RECORDING")
                            .switchIfEmpty(Mono.defer(() -> {
                                ScreenRecording recording = ScreenRecording.builder()
                                        .recruiterId(recruiterId)
                                        .recruiterProjectId(projectId)
                                        .userEmail(userEmail)
                                        .s3ChunkKeys(new ArrayList<>())
                                        .status("RECORDING")
                                        .startedAt(LocalDateTime.now())
                                        .totalSizeBytes(0)
                                        .build();
                                return screenRecordingRepository.save(recording);
                            }))
                            .flatMap(recording -> {
                                List<String> keys = recording.getS3ChunkKeys() != null ? new ArrayList<>(recording.getS3ChunkKeys()) : new ArrayList<>();
                                if (!keys.contains(recordingS3Key)) {
                                    keys.add(recordingS3Key);
                                }
                                recording.setS3ChunkKeys(keys);
                                recording.setTotalSizeBytes(recording.getTotalSizeBytes() + chunkSizeBytes);
                                return screenRecordingRepository.save(recording);
                            });
                }).then();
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

    public reactor.core.publisher.Flux<String> getCandidatesWithCompletedRecordings(String projectId, String recruiterId) {
        return screenRecordingRepository
                .findByRecruiterIdAndRecruiterProjectIdAndStatus(recruiterId, projectId, "COMPLETED")
                .map(ScreenRecording::getUserEmail)
                .distinct();
    }

    public reactor.core.publisher.Flux<ScreenRecording> getCompletedRecordingsForCandidate(String projectId, String userEmail, String recruiterId) {
        return screenRecordingRepository
                .findByRecruiterIdAndRecruiterProjectIdAndUserEmailAndStatus(recruiterId, projectId, userEmail, "COMPLETED");
    }
}
