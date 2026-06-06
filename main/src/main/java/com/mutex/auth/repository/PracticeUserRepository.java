package com.mutex.auth.repository;

import com.mutex.auth.model.PracticeUser;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public interface PracticeUserRepository extends ReactiveMongoRepository<PracticeUser, String> {
    Mono<PracticeUser> findByEmail(String email);

    Mono<Boolean> existsByEmail(String email);
}
