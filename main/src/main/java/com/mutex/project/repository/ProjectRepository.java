package com.mutex.project.repository;

import com.mutex.project.model.Project;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ProjectRepository extends ReactiveMongoRepository<Project, String> {
    @Query("{ 'ownerId': ?0, 'active': 1 }")
    Flux<Project> findByOwnerId(String ownerId);

    @Query("{ 'tenantId': ?0, 'ownerId': ?1, 'active': 1 }")
    Flux<Project> findByTenantIdAndOwnerId(
            String tenantId,
            String ownerId);

    @Query("{ '_id': ?0, 'ownerId': ?1, 'active': 1 }")
    Mono<Project> findByIdAndOwnerId(String id, String ownerId);

    @Query("{ '_id': ?0, 'tenantId': ?1, 'ownerId': ?2, 'active': 1 }")
    Mono<Project> findByIdAndTenantIdAndOwnerId(
            String id,
            String tenantId,
            String ownerId);

    @Query("{ '_id': ?0, 'tenantId': ?1, 'active': 1 }")
    Mono<Project> findByIdAndTenantId(String id, String tenantId);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<Project> findById(String id);

    @Query("{ 'active': 1 }")
    Flux<Project> findAll();
}
