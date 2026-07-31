package com.mutex.common.dto;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PageResponseTest {

    @Test
    void reportsStableMetadataForDatabasePages() {
        PageResponse<String> page = PageResponse.of(
                List.of("c", "d"),
                1,
                2,
                5);

        assertEquals(List.of("c", "d"), page.items());
        assertEquals(3, page.totalPages());
        assertFalse(page.first());
        assertFalse(page.last());
    }

    @Test
    void safelySlicesBoundedInMemoryOperationalQueues() {
        PageResponse<Integer> page = PageResponse.slice(
                List.of(1, 2, 3, 4, 5),
                2,
                2);

        assertEquals(List.of(5), page.items());
        assertEquals(5, page.totalElements());
        assertEquals(3, page.totalPages());
        assertTrue(page.last());
    }

    @Test
    void returnsAnEmptyOutOfRangePageWithoutThrowing() {
        PageResponse<Integer> page = PageResponse.slice(
                List.of(1, 2),
                5,
                10);

        assertTrue(page.items().isEmpty());
        assertEquals(2, page.totalElements());
        assertTrue(page.last());
    }
}
