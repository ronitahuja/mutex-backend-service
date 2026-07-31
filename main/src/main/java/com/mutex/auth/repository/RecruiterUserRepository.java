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

    @Query("{ 'companyEmail': ?0, 'tenantId': ?1, 'active': 1 }")
    Mono<RecruiterUser> findByCompanyEmailAndTenantId(
            String companyEmail,
            String tenantId);

    default Mono<Boolean> existsByCompanyEmail(String companyEmail) {
        return existsByCompanyEmailAndActive(companyEmail, 1);
    }
    
    Mono<Boolean> existsByCompanyEmailAndActive(String companyEmail, int active);
    Mono<Boolean> existsByCompanyEmailAndTenantIdAndActive(
            String companyEmail,
            String tenantId,
            int active);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<RecruiterUser> findById(String id);

    @Query("{ '_id': ?0, 'tenantId': ?1, 'active': 1 }")
    Mono<RecruiterUser> findByIdAndTenantId(String id, String tenantId);

    @Query("{ 'active': 1 }")
    Flux<RecruiterUser> findAll();

    @Query("{ 'tenantId': ?0, 'active': 1 }")
    Flux<RecruiterUser> findByTenantId(String tenantId);

    Flux<RecruiterUser> findAllByTenantId(String tenantId);
}
