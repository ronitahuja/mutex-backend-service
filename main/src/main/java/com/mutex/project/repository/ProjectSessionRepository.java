package com.mutex.project.repository;

import com.mutex.project.model.ProjectSession;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ProjectSessionRepository extends ReactiveMongoRepository<ProjectSession, String> {
    @Query("{ 'candidateEmail': ?0, 'active': 1 }")
    Flux<ProjectSession> findByCandidateEmail(String candidateEmail);

    @Query("{ 'tenantId': ?0, 'candidateEmail': ?1, 'active': 1 }")
    Flux<ProjectSession> findByTenantIdAndCandidateEmail(
            String tenantId,
            String candidateEmail);

    @Query("{ 'candidateEmail': ?0, 'status': ?1, 'active': 1 }")
    Flux<ProjectSession> findByCandidateEmailAndStatus(
            String candidateEmail,
            String status);

    @Query("{ 'projectId': ?0, 'status': ?1, 'active': 1 }")
    Flux<ProjectSession> findByProjectIdAndStatus(String projectId, String status);

    Mono<ProjectSession>
    findFirstByProjectIdAndCandidateEmailAndActiveOrderByCreatedAtDesc(
            String projectId,
            String candidateEmail,
            int active);

    Mono<ProjectSession>
    findFirstByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByCreatedAtDesc(
            String tenantId,
            String projectId,
            String candidateEmail,
            int active);


    Mono<ProjectSession>
    findFirstByProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
            String projectId,
            String candidateEmail,
            java.time.LocalDateTime accessStartedAt,
            int active);

    Mono<ProjectSession>
    findFirstByTenantIdAndProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
            String tenantId,
            String projectId,
            String candidateEmail,
            java.time.LocalDateTime accessStartedAt,
            int active);

    Flux<ProjectSession>
    findAllByTenantIdAndProjectIdAndCandidateEmailAndAccessStartedAtAndActiveOrderByCreatedAtDesc(
            String tenantId,
            String projectId,
            String candidateEmail,
            java.time.LocalDateTime accessStartedAt,
            int active);

    Flux<ProjectSession>
    findAllByProjectIdAndCandidateEmailAndActiveOrderByCreatedAtDesc(
            String projectId,
            String candidateEmail,
            int active);

    Flux<ProjectSession>
    findAllByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByCreatedAtDesc(
            String tenantId,
            String projectId,
            String candidateEmail,
            int active);

    Mono<ProjectSession>
    findFirstByProjectIdAndCandidateEmailAndSubmittedAtIsNotNullOrderBySubmittedAtDesc(
            String projectId,
            String candidateEmail);

    Mono<ProjectSession>
    findFirstByTenantIdAndProjectIdAndCandidateEmailAndSubmittedAtIsNotNullOrderBySubmittedAtDesc(
            String tenantId,
            String projectId,
            String candidateEmail);

    @Query(value = "{ 'candidateEmail': ?0, 'active': 1 }", count = true)
    Mono<Long> countByCandidateEmail(String candidateEmail);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<ProjectSession> findById(String id);

    @Query("{ '_id': ?0, 'tenantId': ?1, 'active': 1 }")
    Mono<ProjectSession> findByIdAndTenantId(String id, String tenantId);

    @Query("{ 'active': 1 }")
    Flux<ProjectSession> findAll();
}
