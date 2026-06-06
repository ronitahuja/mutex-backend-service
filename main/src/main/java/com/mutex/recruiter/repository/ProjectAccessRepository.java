package com.mutex.recruiter.repository;

import com.mutex.recruiter.model.ProjectAccess;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ProjectAccessRepository extends ReactiveMongoRepository<ProjectAccess, String> {
    Flux<ProjectAccess> findByRecruiterProjectId(String recruiterProjectId);

    Mono<ProjectAccess> findByRecruiterProjectIdAndUserEmail(String recruiterProjectId, String userEmail);

    Flux<ProjectAccess> findByUserEmailAndActiveTrue(String userEmail);

    Mono<Boolean> existsByRecruiterProjectIdAndUserEmailAndActiveTrue(String recruiterProjectId, String userEmail);

    Mono<Void> deleteByRecruiterProjectId(String recruiterProjectId);
}
