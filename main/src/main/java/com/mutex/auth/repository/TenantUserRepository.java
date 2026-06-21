package com.mutex.auth.repository;

import com.mutex.auth.model.TenantUser;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public interface TenantUserRepository extends ReactiveMongoRepository<TenantUser, String> {
    Mono<TenantUser> findByEmail(String email);
    Mono<Boolean> existsByEmail(String email);
    Mono<Boolean> existsByEmailAndActive(String email, int active);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<TenantUser> findById(String id);
}
