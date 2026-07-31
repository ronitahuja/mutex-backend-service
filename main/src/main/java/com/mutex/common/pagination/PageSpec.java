package com.mutex.common.pagination;

import com.mutex.common.exception.ApiException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Query;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public record PageSpec(
        int page,
        int size,
        String search,
        String sortField,
        Sort.Direction sortDirection) {
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    private static final int MAX_SEARCH_LENGTH = 160;

    public static PageSpec of(
            Integer page,
            Integer size,
            String search,
            String sortBy,
            String sortDirection,
            Map<String, String> allowedSorts,
            String defaultSort,
            Sort.Direction defaultDirection) {
        int normalizedPage = page == null ? 0 : page;
        int normalizedSize = size == null ? DEFAULT_SIZE : size;
        if (normalizedPage < 0) {
            throw ApiException.badRequest("Page must not be negative");
        }
        if (normalizedSize < 1 || normalizedSize > MAX_SIZE) {
            throw ApiException.badRequest(
                    "Page size must be between 1 and " + MAX_SIZE);
        }
        String normalizedSearch = search == null ? "" : search.trim();
        if (normalizedSearch.length() > MAX_SEARCH_LENGTH) {
            throw ApiException.badRequest(
                    "Search must not exceed " + MAX_SEARCH_LENGTH
                            + " characters");
        }

        String requestedSort = sortBy == null || sortBy.isBlank()
                ? defaultSort
                : sortBy.trim();
        String resolvedSort = allowedSorts.get(requestedSort);
        if (resolvedSort == null) {
            throw ApiException.badRequest("Unsupported sort field");
        }

        Sort.Direction direction = defaultDirection;
        if (sortDirection != null && !sortDirection.isBlank()) {
            try {
                direction = Sort.Direction.fromString(
                        sortDirection.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                throw ApiException.badRequest(
                        "Sort direction must be asc or desc");
            }
        }
        return new PageSpec(
                normalizedPage,
                normalizedSize,
                normalizedSearch,
                resolvedSort,
                direction);
    }

    public Query apply(Query query) {
        return query
                .with(Sort.by(sortDirection, sortField)
                        .and(Sort.by(sortDirection, "_id")))
                .skip((long) page * size)
                .limit(size);
    }

    public Pattern searchPattern() {
        return Pattern.compile(
                Pattern.quote(search),
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
