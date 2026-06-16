package com.mutex.project.repository;

import com.mutex.project.model.Project;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ProjectRepository extends ReactiveMongoRepository<Project, String> {
    @Query("{ 'isPublic': true, 'status': ?0, 'active': 1 }")
    Flux<Project> findByIsPublicTrueAndStatus(String status);

    @Query("{ 'isPublic': true, 'category': ?0, 'status': ?1, 'active': 1 }")
    Flux<Project> findByIsPublicTrueAndCategoryAndStatus(String category, String status);

    @Query("{ 'isPublic': true, 'languages': ?0, 'status': ?1, 'active': 1 }")
    Flux<Project> findByIsPublicTrueAndLanguagesContainsAndStatus(String language, String status);

    @Query("{ 'isPublic': true, 'category': ?0, 'languages': ?1, 'status': ?2, 'active': 1 }")
    Flux<Project> findByIsPublicTrueAndCategoryAndLanguagesContainsAndStatus(String category, String language, String status);

    @Query("{ 'ownerId': ?0, 'active': 1 }")
    Flux<Project> findByOwnerId(String ownerId);

    @Query("{ '_id': ?0, 'ownerId': ?1, 'active': 1 }")
    Mono<Project> findByIdAndOwnerId(String id, String ownerId);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<Project> findById(String id);

    @Query("{ 'active': 1 }")
    Flux<Project> findAll();
}
