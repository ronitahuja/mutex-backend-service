package com.mutex.recruiter.repository;

import com.mutex.recruiter.model.ScreenRecording;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ScreenRecordingRepository extends ReactiveMongoRepository<ScreenRecording, String> {
    Mono<ScreenRecording>
    findFirstByProjectSessionIdAndActiveOrderByStartedAtDesc(
            String projectSessionId,
            int active);

    Mono<ScreenRecording>
    findFirstByTenantIdAndProjectSessionIdAndActiveOrderByStartedAtDesc(
            String tenantId,
            String projectSessionId,
            int active);

    Flux<ScreenRecording>
    findAllByProjectIdAndCandidateEmailAndStatusAndActiveOrderByStartedAtDescIdDesc(
            String projectId,
            String candidateEmail,
            String status,
            int active);

    Flux<ScreenRecording>
    findAllByTenantIdAndProjectIdAndCandidateEmailAndStatusAndActiveOrderByStartedAtDescIdDesc(
            String tenantId,
            String projectId,
            String candidateEmail,
            String status,
            int active);

    Flux<ScreenRecording>
    findAllByProjectIdAndCandidateEmailAndActiveOrderByStartedAtDescIdDesc(
            String projectId,
            String candidateEmail,
            int active);

    @Query("{ 'projectId': ?0, 'active': 1 }")
    Flux<ScreenRecording> findByProjectId(String projectId);

    @Query("{ 'tenantId': ?0, 'projectId': ?1, 'active': 1 }")
    Flux<ScreenRecording> findByTenantIdAndProjectId(
            String tenantId,
            String projectId);

    @Query("{ 'projectId': ?0, 'candidateEmail': ?1, 'active': 1 }")
    Flux<ScreenRecording> findByProjectIdAndCandidateEmail(
            String projectId,
            String candidateEmail);

    @Query("{ 'recruiterId': ?0, 'projectId': ?1, 'status': ?2, 'active': 1 }")
    Flux<ScreenRecording> findByRecruiterIdAndProjectIdAndStatus(
            String recruiterId, String projectId, String status);

    @Query("{ 'recruiterId': ?0, 'projectId': ?1, 'active': 1 }")
    Flux<ScreenRecording> findByRecruiterIdAndProjectId(
            String recruiterId, String projectId);

    @Query("{ 'recruiterId': ?0, 'projectId': ?1, 'candidateEmail': ?2, 'status': ?3, 'active': 1 }")
    Flux<ScreenRecording> findByRecruiterIdAndProjectIdAndCandidateEmailAndStatus(
            String recruiterId, String projectId, String candidateEmail, String status);

    @Query("{ 'recruiterId': ?0, 'projectId': ?1, 'candidateEmail': ?2, 'active': 1 }")
    Flux<ScreenRecording> findByRecruiterIdAndProjectIdAndCandidateEmail(
            String recruiterId, String projectId, String candidateEmail);

    @Query("{ 'tenantId': ?0, 'recruiterId': ?1, 'projectId': ?2, 'candidateEmail': ?3, 'active': 1 }")
    Flux<ScreenRecording>
    findByTenantIdAndRecruiterIdAndProjectIdAndCandidateEmail(
            String tenantId,
            String recruiterId,
            String projectId,
            String candidateEmail);

    Mono<Void> deleteByProjectId(String projectId);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<ScreenRecording> findById(String id);

    @Query("{ '_id': ?0, 'tenantId': ?1, 'active': 1 }")
    Mono<ScreenRecording> findByIdAndTenantId(String id, String tenantId);

    @Query("{ 'active': 1 }")
    Flux<ScreenRecording> findAll();
}
