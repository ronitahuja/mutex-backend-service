package com.mutex.interview.repository;

import com.mutex.interview.model.InterviewChat;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Flux;

public interface InterviewChatRepository extends ReactiveMongoRepository<InterviewChat, String> {
    Flux<InterviewChat> findByTemplateIdAndCandidateEmailOrderByTimestampAsc(String templateId, String candidateEmail);
}
