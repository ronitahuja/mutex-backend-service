package com.mutex.terminal.repository;

import com.mutex.terminal.model.ProjectImage;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface ProjectImageRepository extends ReactiveMongoRepository<ProjectImage, String> {
    Mono<ProjectImage> findFirstByProjectIdAndStatusAndActiveOrderByCreatedAtDesc(
            String projectId,
            String status,
            int active);

    Mono<ProjectImage>
    findFirstByTenantIdAndProjectIdAndStatusAndActiveOrderByCreatedAtDesc(
            String tenantId,
            String projectId,
            String status,
            int active);

    Flux<ProjectImage> findByProjectIdOrderByCreatedAtDesc(String projectId);

    Mono<ProjectImage> findByIdAndTenantId(String id, String tenantId);
}
