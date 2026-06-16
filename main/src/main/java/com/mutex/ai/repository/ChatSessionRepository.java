package com.mutex.ai.repository;

import com.mutex.ai.model.ChatSession;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ChatSessionRepository extends ReactiveMongoRepository<ChatSession, String> {
    @Query("{ 'projectId': ?0, 'userId': ?1, 'active': 1 }")
    Mono<ChatSession> findByProjectIdAndUserId(String projectId, String userId);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<ChatSession> findById(String id);

    @Query("{ 'active': 1 }")
    Flux<ChatSession> findAll();
}
