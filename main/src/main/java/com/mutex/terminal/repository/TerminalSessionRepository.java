package com.mutex.terminal.repository;

import com.mutex.terminal.model.TerminalSession;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface TerminalSessionRepository extends ReactiveMongoRepository<TerminalSession, String> {
    @Query(
            value = "{ 'projectSessionId': ?0, 'status': ?1, 'active': 1 }",
            sort = "{ 'createdAt': -1 }")
    Mono<TerminalSession>
    findFirstByProjectSessionIdAndStatusOrderByCreatedAtDesc(
            String projectSessionId,
            String status);

    @Query(
            value = "{ 'tenantId': ?0, 'projectSessionId': ?1, 'status': ?2, 'active': 1 }",
            sort = "{ 'createdAt': -1 }")
    Mono<TerminalSession>
    findFirstByTenantIdAndProjectSessionIdAndStatusOrderByCreatedAtDesc(
            String tenantId,
            String projectSessionId,
            String status);

    @Query("{ 'containerId': ?0, 'active': 1 }")
    Mono<TerminalSession> findByContainerId(String containerId);

    @Query("{ 'status': ?0, 'active': 1 }")
    Flux<TerminalSession> findByStatus(String status);

    @Query("{ 'candidateEmail': ?0, 'active': 1 }")
    Flux<TerminalSession> findByCandidateEmail(String candidateEmail);

    @Query("{ 'projectSessionId': ?0, 'status': ?1, 'active': 1 }")
    Flux<TerminalSession> findByProjectSessionIdAndStatus(
            String projectSessionId,
            String status);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<TerminalSession> findById(String id);

    @Query("{ '_id': ?0, 'tenantId': ?1, 'active': 1 }")
    Mono<TerminalSession> findByIdAndTenantId(String id, String tenantId);

    @Query("{ 'active': 1 }")
    Flux<TerminalSession> findAll();
}
