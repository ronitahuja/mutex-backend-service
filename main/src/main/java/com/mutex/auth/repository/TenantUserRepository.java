package com.mutex.auth.repository;

import com.mutex.auth.model.TenantUser;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Collection;

@Repository
public interface TenantUserRepository extends ReactiveMongoRepository<TenantUser, String> {
    @Query("{ 'email': ?0, 'active': 1 }")
    Mono<TenantUser> findByEmail(String email);

    @Query("{ 'email': ?0, 'tenantId': ?1, 'active': 1 }")
    Mono<TenantUser> findByEmailAndTenantId(
            String email,
            String tenantId);

    Mono<Boolean> existsByEmail(String email);
    Mono<Boolean> existsByEmailAndTenantIdAndActive(
            String email,
            String tenantId,
            int active);
    Mono<Boolean> existsByEmailAndActive(String email, int active);

    @Query("{ '_id': ?0, 'active': 1 }")
    Mono<TenantUser> findById(String id);

    @Query("{ '_id': ?0, 'tenantId': ?1, 'active': 1 }")
    Mono<TenantUser> findByIdAndTenantId(String id, String tenantId);

    Mono<Boolean> existsByTenantIdAndActive(String tenantId, int active);
    Mono<Boolean> existsByTenantIdAndActiveAndEmailVerified(
            String tenantId,
            int active,
            boolean emailVerified);

    Mono<Long> countByTenantIdAndActive(String tenantId, int active);

    Mono<TenantUser> findFirstByTenantIdAndActiveOrderByCreatedAtAsc(
            String tenantId,
            int active);

    Flux<TenantUser> findAllByTenantId(String tenantId);

    @Query("""
            {
              'tenantId': ?0,
              '$or': [
                { '_id': { '$in': ?1 } },
                { 'email': { '$in': ?1 } }
              ]
            }
            """)
    Flux<TenantUser> findCreatorAccounts(
            String tenantId,
            Collection<String> creatorKeys);

    @Query("{ 'active': 1 }")
    Flux<TenantUser> findAll();
}
