package com.mutex.common.pagination;

import com.mutex.common.exception.ApiException;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Query;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PageSpecTest {
    private static final Map<String, String> SORTS = Map.of(
            "createdAt", "createdAt",
            "name", "name");

    @Test
    void appliesStableZeroBasedPagingAndAllowlistedSorting() {
        PageSpec spec = PageSpec.of(
                2,
                25,
                "  Candidate.*  ",
                "name",
                "asc",
                SORTS,
                "createdAt",
                Sort.Direction.DESC);

        Query query = spec.apply(new Query());

        assertEquals(2, spec.page());
        assertEquals(25, spec.size());
        assertEquals("Candidate.*", spec.search());
        assertEquals(50, query.getSkip());
        assertEquals(25, query.getLimit());
        assertEquals(
                new Document("name", 1).append("_id", 1),
                query.getSortObject());
        assertTrue(spec.searchPattern().matcher("candidate.*").find());
        assertTrue(!spec.searchPattern().matcher("candidate-anything").find());
    }

    @Test
    void rejectsInvalidPageSizeSearchAndSortInputs() {
        assertBadRequest(-1, 20, "", "createdAt", "desc");
        assertBadRequest(0, 0, "", "createdAt", "desc");
        assertBadRequest(
                0,
                PageSpec.MAX_SIZE + 1,
                "",
                "createdAt",
                "desc");
        assertBadRequest(0, 20, "x".repeat(161), "createdAt", "desc");
        assertBadRequest(0, 20, "", "password", "desc");
        assertBadRequest(0, 20, "", "createdAt", "sideways");
    }

    private static void assertBadRequest(
            Integer page,
            Integer size,
            String search,
            String sortBy,
            String direction) {
        ApiException exception = assertThrows(
                ApiException.class,
                () -> PageSpec.of(
                        page,
                        size,
                        search,
                        sortBy,
                        direction,
                        SORTS,
                        "createdAt",
                        Sort.Direction.DESC));
        assertEquals(400, exception.getStatus().value());
    }
}
