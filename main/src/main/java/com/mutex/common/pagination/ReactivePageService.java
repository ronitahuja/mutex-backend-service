package com.mutex.common.pagination;

import com.mutex.common.dto.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
@RequiredArgsConstructor
public class ReactivePageService {
    private final ReactiveMongoTemplate mongoTemplate;

    public <T> Mono<PageResponse<T>> find(
            Query baseQuery,
            PageSpec pageSpec,
            Class<T> entityType) {
        Query countQuery = Query.of(baseQuery);
        Query pageQuery = pageSpec.apply(Query.of(baseQuery));
        return Mono.zip(
                        mongoTemplate.count(countQuery, entityType),
                        mongoTemplate.find(pageQuery, entityType).collectList())
                .map(result -> PageResponse.of(
                        result.getT2(),
                        pageSpec.page(),
                        pageSpec.size(),
                        result.getT1()));
    }
}
