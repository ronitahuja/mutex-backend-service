package com.mutex.recruiter.repository;

import com.mutex.recruiter.model.ProjectAccess;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ProjectAccessRepository extends ReactiveMongoRepository<ProjectAccess, String> {
    @Query(value = "{ 'projectId': ?0, 'active': 1 }", sort = "{ 'grantedAt': -1 }")
    Flux<ProjectAccess> findByProjectId(String projectId);

    @Query(
            value = "{ 'tenantId': ?0, 'projectId': ?1, 'active': 1 }",
            sort = "{ 'grantedAt': -1 }")
    Flux<ProjectAccess> findByTenantIdAndProjectId(
            String tenantId,
            String projectId);

    Flux<ProjectAccess>
    findAllByProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
            String projectId,
            String candidateEmail,
            int active);

    Flux<ProjectAccess>
    findAllByTenantIdAndProjectIdAndCandidateEmailAndActiveOrderByGrantedAtDescIdDesc(
            String tenantId,
            String projectId,
            String candidateEmail,
            int active);

    @Query("{ 'candidateEmail': ?0, 'active': 1 }")
    Flux<ProjectAccess> findByCandidateEmail(String candidateEmail);

    @Query("{ 'invitationTokenHash': ?0, 'active': 1 }")
    Mono<ProjectAccess> findByInvitationTokenHash(String invitationTokenHash);

    @Query("{ 'invitationTokenHash': ?0, 'tenantId': ?1, 'active': 1 }")
    Mono<ProjectAccess> findByInvitationTokenHashAndTenantId(
            String invitationTokenHash,
            String tenantId);

    default Flux<ProjectAccess> findByCandidateEmailAndActiveTrue(
            String candidateEmail) {
        return findByCandidateEmail(candidateEmail);
    }

    @Query(
            value = "{ 'projectId': ?0, 'candidateEmail': ?1, 'active': 1 }",
            exists = true)
    Mono<Boolean> existsByProjectIdAndCandidateEmail(
            String projectId,
            String candidateEmail);

    @Query(
            value = "{ 'tenantId': ?0, 'projectId': ?1, 'candidateEmail': ?2, 'active': 1 }",
            exists = true)
    Mono<Boolean> existsByTenantIdAndProjectIdAndCandidateEmail(
            String tenantId,
            String projectId,
            String candidateEmail);

    default Mono<Boolean> existsByProjectIdAndCandidateEmailAndActiveTrue(
            String projectId,
            String candidateEmail) {
        return existsByProjectIdAndCandidateEmail(projectId, candidateEmail);
    }

    Mono<Void> deleteByProjectId(String projectId);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<ProjectAccess> findById(String id);

    @Query("{ '_id': ?0, 'tenantId': ?1, 'active': 1 }")
    Mono<ProjectAccess> findByIdAndTenantId(String id, String tenantId);

    @Query("{ 'active': 1 }")
    Flux<ProjectAccess> findAll();
}
