package com.mutex.project.repository;

import com.mutex.project.model.Project;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ProjectRepository extends ReactiveMongoRepository<Project, String> {
    Flux<Project> findByIsPublicTrueAndStatus(String status);
    Flux<Project> findByIsPublicTrueAndCategoryAndStatus(String category, String status);
    Flux<Project> findByIsPublicTrueAndLanguageAndStatus(String language, String status);
    Flux<Project> findByIsPublicTrueAndCategoryAndLanguageAndStatus(String category, String language, String status);
    
    Flux<Project> findByOwnerId(String ownerId);
    Mono<Project> findByIdAndOwnerId(String id, String ownerId);
}
