package com.mutex.recruiter.repository;

import com.mutex.recruiter.model.UserLLMSettings;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public interface UserLLMSettingsRepository extends ReactiveMongoRepository<UserLLMSettings, String> {
    Mono<UserLLMSettings> findByRecruiterProjectIdAndUserEmail(String recruiterProjectId, String userEmail);

    Mono<Void> deleteByRecruiterProjectId(String recruiterProjectId);
}
