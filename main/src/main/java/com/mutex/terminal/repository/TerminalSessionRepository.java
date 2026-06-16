package com.mutex.terminal.repository;

import com.mutex.terminal.model.TerminalSession;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface TerminalSessionRepository extends ReactiveMongoRepository<TerminalSession, String> {
    @Query(value = "{ 'sessionId': ?0, 'status': ?1, 'active': 1 }", sort = "{ 'createdAt': -1 }")
    Mono<TerminalSession> findFirstBySessionIdAndStatusOrderByCreatedAtDesc(String projectId, String status);

    @Query("{ 'containerId': ?0, 'active': 1 }")
    Mono<TerminalSession> findByContainerId(String containerId);

    @Query("{ 'status': ?0, 'active': 1 }")
    Flux<TerminalSession> findByStatus(String status);

    @Query("{ 'userId': ?0, 'active': 1 }")
    Flux<TerminalSession> findByUserId(String userId);

    @Query("{ 'sessionId': ?0, 'status': ?1, 'active': 1 }")
    Flux<TerminalSession> findBySessionIdAndStatus(String projectId, String status);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<TerminalSession> findById(String id);

    @Query("{ 'active': 1 }")
    Flux<TerminalSession> findAll();
}
