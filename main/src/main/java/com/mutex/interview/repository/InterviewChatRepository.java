package com.mutex.interview.repository;

import com.mutex.interview.model.InterviewChat;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Mono;

public interface InterviewChatRepository extends ReactiveMongoRepository<InterviewChat, String> {
    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<InterviewChat> findById(String id);

    @Query("{ '_id': ?0, 'tenantId': ?1, 'active': 1 }")
    Mono<InterviewChat> findByIdAndTenantId(String id, String tenantId);
}
