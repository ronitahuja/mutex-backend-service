package com.mutex.admin;

import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface AdminUserRepository extends ReactiveMongoRepository<AdminUser, String> {
    @Query("{ 'email': ?0, 'active': 1 }")
    Mono<AdminUser> findByEmail(String email);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<AdminUser> findById(String id);

    @Query("{ 'active': 1 }")
    Flux<AdminUser> findAll();
}
