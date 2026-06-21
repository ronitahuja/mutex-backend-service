package com.mutex.auth.repository;

import com.mutex.auth.model.RecruiterUser;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface RecruiterUserRepository extends ReactiveMongoRepository<RecruiterUser, String> {
    @Query("{ 'companyEmail': ?0, 'active': 1 }")
    Mono<RecruiterUser> findByCompanyEmail(String companyEmail);

    default Mono<Boolean> existsByCompanyEmail(String companyEmail) {
        return existsByCompanyEmailAndActive(companyEmail, 1);
    }
    
    Mono<Boolean> existsByCompanyEmailAndActive(String companyEmail, int active);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<RecruiterUser> findById(String id);

    @Query("{ 'active': 1 }")
    Flux<RecruiterUser> findAll();

    @Query("{ 'tenantId': ?0, 'active': 1 }")
    Flux<RecruiterUser> findByTenantId(String tenantId);
}
