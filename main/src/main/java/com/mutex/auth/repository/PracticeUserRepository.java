package com.mutex.auth.repository;

import com.mutex.auth.model.PracticeUser;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface PracticeUserRepository extends ReactiveMongoRepository<PracticeUser, String> {
    @Query("{ 'email': ?0, 'active': 1 }")
    Mono<PracticeUser> findByEmail(String email);

    default Mono<Boolean> existsByEmail(String email) {
        return existsByEmailAndActive(email, 1);
    }
    
    Mono<Boolean> existsByEmailAndActive(String email, int active);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<PracticeUser> findById(String id);

    @Query("{ 'active': 1 }")
    Flux<PracticeUser> findAll();
}
