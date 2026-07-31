package com.mutex.recruiter.repository;

import com.mutex.recruiter.model.RecruiterMcpServer;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface RecruiterMcpServerRepository
        extends ReactiveMongoRepository<RecruiterMcpServer, String> {

    Flux<RecruiterMcpServer>
    findAllByTenantIdAndOwnerIdAndActiveOrderByServerLabelAsc(
            String tenantId,
            String ownerId,
            int active);

    Mono<RecruiterMcpServer>
    findByIdAndTenantIdAndOwnerIdAndActive(
            String id,
            String tenantId,
            String ownerId,
            int active);

    Mono<RecruiterMcpServer>
    findByTenantIdAndOwnerIdAndNormalizedLabelAndActive(
            String tenantId,
            String ownerId,
            String normalizedLabel,
            int active);
}
