package com.mutex.recruiter.repository;

import com.mutex.recruiter.model.ScreenRecording;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ScreenRecordingRepository extends ReactiveMongoRepository<ScreenRecording, String> {
    @Query("{ 'recruiterProjectId': ?0, 'userEmail': ?1, 'status': ?2, 'active': 1 }")
    Mono<ScreenRecording> findByRecruiterProjectIdAndUserEmailAndStatus(
            String recruiterProjectId, String userEmail, String status);

    @Query("{ 'recruiterProjectId': ?0, 'active': 1 }")
    Flux<ScreenRecording> findByRecruiterProjectId(String recruiterProjectId);

    @Query("{ 'recruiterProjectId': ?0, 'userEmail': ?1, 'active': 1 }")
    Flux<ScreenRecording> findByRecruiterProjectIdAndUserEmail(String recruiterProjectId, String userEmail);
    
    @Query("{ 'recruiterId': ?0, 'recruiterProjectId': ?1, 'status': ?2, 'active': 1 }")
    Flux<ScreenRecording> findByRecruiterIdAndRecruiterProjectIdAndStatus(
            String recruiterId, String recruiterProjectId, String status);

    @Query("{ 'recruiterId': ?0, 'recruiterProjectId': ?1, 'userEmail': ?2, 'status': ?3, 'active': 1 }")
    Flux<ScreenRecording> findByRecruiterIdAndRecruiterProjectIdAndUserEmailAndStatus(
            String recruiterId, String recruiterProjectId, String userEmail, String status);

    Mono<Void> deleteByRecruiterProjectId(String recruiterProjectId);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<ScreenRecording> findById(String id);

    @Query("{ 'active': 1 }")
    Flux<ScreenRecording> findAll();
}
