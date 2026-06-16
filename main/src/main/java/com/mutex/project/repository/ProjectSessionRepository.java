package com.mutex.project.repository;

import com.mutex.project.model.ProjectSession;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ProjectSessionRepository extends ReactiveMongoRepository<ProjectSession, String> {
    @Query("{ 'userId': ?0, 'active': 1 }")
    Flux<ProjectSession> findByUserId(String userId);

    @Query("{ 'userId': ?0, 'status': ?1, 'active': 1 }")
    Flux<ProjectSession> findByUserIdAndStatus(String userId, String status);

    @Query("{ 'projectId': ?0, 'status': ?1, 'active': 1 }")
    Flux<ProjectSession> findByProjectIdAndStatus(String projectId, String status);

    @Query(value = "{ 'userId': ?0, 'active': 1 }", count = true)
    Mono<Long> countByUserId(String userId);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<ProjectSession> findById(String id);

    @Query("{ 'active': 1 }")
    Flux<ProjectSession> findAll();
}
