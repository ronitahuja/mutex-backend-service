package com.mutex.project.repository;

import com.mutex.project.model.ProjectSession;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ProjectSessionRepository extends ReactiveMongoRepository<ProjectSession, String> {
    Flux<ProjectSession> findByUserId(String userId);

    Flux<ProjectSession> findByUserIdAndStatus(String userId, String status);

    Flux<ProjectSession> findByTemplateIdAndStatus(String templateId, String status);

    Mono<Long> countByUserId(String userId);
}
