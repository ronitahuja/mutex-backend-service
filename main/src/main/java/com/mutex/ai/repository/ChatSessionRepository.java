package com.mutex.ai.repository;

import com.mutex.ai.model.ChatSession;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ChatSessionRepository extends ReactiveMongoRepository<ChatSession, String> {
    @Query(
            value = "{ 'projectSessionId': ?0, 'candidateEmail': ?1, 'active': 1 }",
            sort = "{ 'updatedAt': -1, '_id': -1 }")
    Flux<ChatSession> findAllByProjectSessionIdAndCandidateEmail(
            String projectSessionId,
            String candidateEmail);

    @Query(
            value = "{ 'tenantId': ?0, 'projectSessionId': ?1, 'candidateEmail': ?2, 'active': 1 }",
            sort = "{ 'updatedAt': -1, '_id': -1 }")
    Flux<ChatSession> findAllByTenantIdAndProjectSessionIdAndCandidateEmail(
            String tenantId,
            String projectSessionId,
            String candidateEmail);

    @Query(
            "{ '_id': ?0, 'projectSessionId': ?1, 'candidateEmail': ?2, 'active': 1 }")
    Mono<ChatSession> findOwnedById(
            String id,
            String projectSessionId,
            String candidateEmail);

    @Query(
            "{ '_id': ?0, 'tenantId': ?1, 'projectSessionId': ?2, 'candidateEmail': ?3, 'active': 1 }")
    Mono<ChatSession> findOwnedByIdAndTenantId(
            String id,
            String tenantId,
            String projectSessionId,
            String candidateEmail);

    @Query("{ 'active': 1 }")
    Flux<ChatSession> findAll();
}
