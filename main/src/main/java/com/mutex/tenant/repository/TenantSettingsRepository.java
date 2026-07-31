package com.mutex.tenant.repository;

import com.mutex.tenant.model.TenantSettings;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface TenantSettingsRepository
        extends ReactiveMongoRepository<TenantSettings, String> {
    Flux<TenantSettings> findAllByOrderByCompanyNameAsc();

    Mono<TenantSettings> findBySubdomain(String subdomain);

    Mono<Boolean> existsBySubdomain(String subdomain);

    @Query("{ 'tenantId': ?0 }")
    Mono<TenantSettings> findFirstByLegacyTenantId(String legacyTenantId);
}
