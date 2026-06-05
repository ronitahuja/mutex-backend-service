package com.mutex.ai.repository;

import com.mutex.ai.model.ChatSession;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public interface ChatSessionRepository extends ReactiveMongoRepository<ChatSession, String> {
    Mono<ChatSession> findByProjectIdAndUserId(String projectId, String userId);
}
