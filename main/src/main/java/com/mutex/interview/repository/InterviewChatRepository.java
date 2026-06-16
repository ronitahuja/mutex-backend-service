package com.mutex.interview.repository;

import com.mutex.interview.model.InterviewChat;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface InterviewChatRepository extends ReactiveMongoRepository<InterviewChat, String> {
    @Query(value = "{ 'projectId': ?0, 'candidateEmail': ?1, 'active': 1 }", sort = "{ 'timestamp': 1 }")
    Flux<InterviewChat> findByProjectIdAndCandidateEmailOrderByTimestampAsc(String projectId, String candidateEmail);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<InterviewChat> findById(String id);

    @Query("{ 'active': 1 }")
    Flux<InterviewChat> findAll();
}
