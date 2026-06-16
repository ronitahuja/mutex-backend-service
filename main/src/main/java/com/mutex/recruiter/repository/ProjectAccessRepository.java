package com.mutex.recruiter.repository;

import com.mutex.recruiter.model.ProjectAccess;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ProjectAccessRepository extends ReactiveMongoRepository<ProjectAccess, String> {
    @Query("{ 'recruiterProjectId': ?0, 'active': 1 }")
    Flux<ProjectAccess> findByRecruiterProjectId(String recruiterProjectId);

    @Query("{ 'recruiterProjectId': ?0, 'userEmail': ?1, 'active': 1 }")
    Mono<ProjectAccess> findByRecruiterProjectIdAndUserEmail(String recruiterProjectId, String userEmail);

    @Query("{ 'userEmail': ?0, 'active': 1 }")
    Flux<ProjectAccess> findByUserEmail(String userEmail);

    default Flux<ProjectAccess> findByUserEmailAndActiveTrue(String userEmail) {
        return findByUserEmail(userEmail);
    }

    @Query(value = "{ 'recruiterProjectId': ?0, 'userEmail': ?1, 'active': 1 }", exists = true)
    Mono<Boolean> existsByRecruiterProjectIdAndUserEmail(String recruiterProjectId, String userEmail);

    default Mono<Boolean> existsByRecruiterProjectIdAndUserEmailAndActiveTrue(String recruiterProjectId, String userEmail) {
        return existsByRecruiterProjectIdAndUserEmail(recruiterProjectId, userEmail);
    }

    Mono<Void> deleteByRecruiterProjectId(String recruiterProjectId);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<ProjectAccess> findById(String id);

    @Query("{ 'active': 1 }")
    Flux<ProjectAccess> findAll();
}
