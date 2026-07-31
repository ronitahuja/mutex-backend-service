package com.mutex.ai.service;

import org.bson.Document;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MongoVectorIndexServiceTest {

    @Test
    void definitionIncludesVectorAndProjectScopedFilterFields() {
        Document definition =
                MongoVectorIndexService.buildDefinition(2048);
        Document index = new Document(
                "latestDefinition",
                definition);

        assertTrue(MongoVectorIndexService.definitionMatches(
                index,
                2048));
        assertFalse(MongoVectorIndexService.definitionMatches(
                index,
                1024));

        List<Document> fields = definition.getList(
                "fields",
                Document.class);
        assertTrue(fields.contains(new Document("type", "filter")
                .append("path", "projectId")));
        assertTrue(fields.contains(new Document("type", "filter")
                .append("path", "embeddingModel")));
    }
}
