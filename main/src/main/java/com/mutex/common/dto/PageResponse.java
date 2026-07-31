package com.mutex.common.dto;

import java.util.List;
import java.util.function.Function;

/**
 * Stable zero-based pagination envelope for collection APIs.
 */
public record PageResponse<T>(
        List<T> items,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last) {

    public static <T> PageResponse<T> of(
            List<T> items,
            int page,
            int size,
            long totalElements) {
        int totalPages = totalElements == 0
                ? 0
                : (int) Math.ceil((double) totalElements / size);
        return new PageResponse<>(
                List.copyOf(items),
                page,
                size,
                totalElements,
                totalPages,
                page == 0,
                totalPages == 0 || page >= totalPages - 1);
    }

    public static <T> PageResponse<T> slice(
            List<T> allItems,
            int page,
            int size) {
        long offset = (long) page * size;
        int start = offset >= allItems.size()
                ? allItems.size()
                : Math.toIntExact(offset);
        int end = Math.min(allItems.size(), start + size);
        return of(
                allItems.subList(start, end),
                page,
                size,
                allItems.size());
    }

    public <R> PageResponse<R> map(Function<T, R> mapper) {
        return withItems(items.stream().map(mapper).toList());
    }

    public <R> PageResponse<R> withItems(List<R> mappedItems) {
        return new PageResponse<>(
                List.copyOf(mappedItems),
                page,
                size,
                totalElements,
                totalPages,
                first,
                last);
    }
}
