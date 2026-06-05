package com.mutex.admin;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public interface AdminUserRepository extends ReactiveMongoRepository<AdminUser, String> {
    Mono<AdminUser> findByEmail(String email);
}
