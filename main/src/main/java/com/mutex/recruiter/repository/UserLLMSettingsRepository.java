package com.mutex.recruiter.repository;

import com.mutex.recruiter.model.UserLLMSettings;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface UserLLMSettingsRepository extends ReactiveMongoRepository<UserLLMSettings, String> {
    @Query("{ 'recruiterProjectId': ?0, 'userEmail': ?1, 'active': 1 }")
    Mono<UserLLMSettings> findByRecruiterProjectIdAndUserEmail(String recruiterProjectId, String userEmail);

    @Query("{ 'recruiterProjectId': ?0, 'active': 1 }")
    Flux<UserLLMSettings> findByRecruiterProjectId(String recruiterProjectId);

    Mono<Void> deleteByRecruiterProjectId(String recruiterProjectId);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<UserLLMSettings> findById(String id);

    @Query("{ 'active': 1 }")
    Flux<UserLLMSettings> findAll();
}
