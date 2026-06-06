package com.mutex.terminal.repository;

import com.mutex.terminal.model.TerminalSession;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface TerminalSessionRepository extends ReactiveMongoRepository<TerminalSession, String> {
    Mono<TerminalSession> findFirstByProjectIdAndStatusOrderByCreatedAtDesc(String projectId, String status);

    Mono<TerminalSession> findByContainerId(String containerId);

    Flux<TerminalSession> findByStatus(String status);

    Flux<TerminalSession> findByUserId(String userId);

    Flux<TerminalSession> findByProjectIdAndStatus(String projectId, String status);
}
