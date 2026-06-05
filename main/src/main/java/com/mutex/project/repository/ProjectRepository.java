package com.mutex.project.repository;

import com.mutex.project.model.Project;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ProjectRepository extends ReactiveMongoRepository<Project, String> {
    Flux<Project> findByUserId(String userId);
    Flux<Project> findByUserIdAndStatus(String userId, String status);
    Mono<Long> countByUserId(String userId);
}
