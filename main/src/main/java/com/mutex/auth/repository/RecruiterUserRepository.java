package com.mutex.auth.repository;

import com.mutex.auth.model.RecruiterUser;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public interface RecruiterUserRepository extends ReactiveMongoRepository<RecruiterUser, String> {
    Mono<RecruiterUser> findByCompanyEmail(String companyEmail);

    Mono<Boolean> existsByCompanyEmail(String companyEmail);
}
