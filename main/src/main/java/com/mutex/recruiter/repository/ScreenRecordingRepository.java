package com.mutex.recruiter.repository;

import com.mutex.recruiter.model.ScreenRecording;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ScreenRecordingRepository extends ReactiveMongoRepository<ScreenRecording, String> {
    Mono<ScreenRecording> findByRecruiterProjectIdAndUserEmailAndStatus(
            String recruiterProjectId, String userEmail, String status);

    Flux<ScreenRecording> findByRecruiterProjectId(String recruiterProjectId);

    Flux<ScreenRecording> findByRecruiterProjectIdAndUserEmail(String recruiterProjectId, String userEmail);

    Mono<Void> deleteByRecruiterProjectId(String recruiterProjectId);
}
