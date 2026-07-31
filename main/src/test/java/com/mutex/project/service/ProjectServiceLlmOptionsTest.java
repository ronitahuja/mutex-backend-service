package com.mutex.project.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mutex.common.exception.ApiException;
import com.mutex.project.model.LlmOption;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProjectServiceLlmOptionsTest {

    @Test
    void onlyExplicitActiveStatusPublishesAProject() {
        assertEquals(
                "ACTIVE",
                ProjectService.normalizeProjectStatus("ACTIVE", "DRAFT"));
        assertEquals(
                "DRAFT",
                ProjectService.normalizeProjectStatus("DRAFT", "ACTIVE"));
        assertEquals(
                "DRAFT",
                ProjectService.normalizeProjectStatus(null, "DRAFT"));
        assertEquals(
                "DRAFT",
                ProjectService.normalizeProjectStatus("ARCHIVED", null));
    }

    @Test
    void normalizesCapabilitiesToOneExclusiveMode() {
        assertEquals(
                List.of("text"),
                ProjectService.normalizeExclusiveCapabilities(null));
        assertEquals(
                List.of("text"),
                ProjectService.normalizeExclusiveCapabilities(List.of("text")));
        assertEquals(
                List.of("action"),
                ProjectService.normalizeExclusiveCapabilities(List.of("action")));
        assertEquals(
                List.of("action"),
                ProjectService.normalizeExclusiveCapabilities(List.of("text", "action")));
    }

    @Test
    void rejectsUnsupportedCapabilities() {
        assertThrows(
                ApiException.class,
                () -> ProjectService.normalizeExclusiveCapabilities(List.of("vision")));
    }

    @Test
    void normalizesRecruiterSystemPrompt() {
        assertEquals(
                "Give hints before complete solutions.",
                ProjectService.normalizeSystemPrompt(
                        "  Give hints before complete solutions.  "));
        assertNull(ProjectService.normalizeSystemPrompt("   "));
    }

    @Test
    void rejectsOversizedRecruiterSystemPrompt() {
        assertThrows(
                ApiException.class,
                () -> ProjectService.normalizeSystemPrompt(
                        "x".repeat(
                                ProjectService.MAX_SYSTEM_PROMPT_LENGTH + 1)));
    }

    @Test
    void preservesEncryptedApiKeyWhenUpdatingAnExistingOption() {
        LlmOption stored = LlmOption.builder()
                .id("option-1")
                .provider("openrouter")
                .model("vendor/old-model")
                .encryptedApiKey("stored-ciphertext")
                .build();
        LlmOption update = LlmOption.builder()
                .id("option-1")
                .provider("openrouter")
                .model("vendor/new-model")
                .build();

        List<LlmOption> merged = ProjectService.secureLlmOptionCredentials(
                List.of(stored),
                List.of(update),
                value -> "encrypted:" + value);

        assertEquals("stored-ciphertext", merged.getFirst().getEncryptedApiKey());
        assertNull(merged.getFirst().getApiKey());
        assertEquals("vendor/new-model", merged.getFirst().getModel());
    }

    @Test
    void encryptsAndClearsApiKeyProvidedForANewOption() {
        LlmOption created = LlmOption.builder()
                .id("option-2")
                .provider("openrouter")
                .model("vendor/model")
                .apiKey("new-secret")
                .build();

        List<LlmOption> merged = ProjectService.secureLlmOptionCredentials(
                List.of(),
                List.of(created),
                value -> "encrypted:" + value);

        assertNull(merged.getFirst().getApiKey());
        assertEquals("encrypted:new-secret", merged.getFirst().getEncryptedApiKey());
    }

    @Test
    void encryptsAndPreservesMcpConfigurationByOptionId() {
        LlmOption created = LlmOption.builder()
                .id("option-action")
                .provider("openai")
                .model("model")
                .mcpConfig("{\"transport\":\"stdio\"}")
                .build();

        List<LlmOption> secured = ProjectService.secureLlmOptionCredentials(
                List.of(),
                List.of(created),
                value -> "encrypted:" + value);

        assertNull(secured.getFirst().getMcpConfig());
        assertEquals(
                "encrypted:{\"transport\":\"stdio\"}",
                secured.getFirst().getEncryptedMcpConfig());

        LlmOption sanitizedUpdate = LlmOption.builder()
                .id("option-action")
                .provider("openai")
                .model("model")
                .build();
        List<LlmOption> updated = ProjectService.secureLlmOptionCredentials(
                secured,
                List.of(sanitizedUpdate),
                value -> "encrypted:" + value);

        assertEquals(
                secured.getFirst().getEncryptedMcpConfig(),
                updated.getFirst().getEncryptedMcpConfig());
    }

    @Test
    void apiKeyIsAbsentFromJsonAndDiagnosticString() throws Exception {
        LlmOption option = LlmOption.builder()
                .id("option-3")
                .provider("openrouter")
                .model("vendor/model")
                .apiKey("provider-secret")
                .encryptedApiKey("provider-ciphertext")
                .mcpConfig("{\"env\":{\"TOKEN\":\"provider-secret\"}}")
                .encryptedMcpConfig("mcp-ciphertext")
                .build();

        String json = new ObjectMapper().writeValueAsString(option);

        assertFalse(json.contains("provider-secret"));
        assertFalse(json.contains("apiKey"));
        assertFalse(json.contains("encryptedApiKey"));
        assertFalse(json.contains("mcpConfig"));
        assertFalse(json.contains("encryptedMcpConfig"));
        org.junit.jupiter.api.Assertions.assertTrue(
                json.contains("\"credentialConfigured\":true"));
        org.junit.jupiter.api.Assertions.assertTrue(
                json.contains("\"toolConnectionConfigured\":true"));
        assertFalse(option.toString().contains("provider-secret"));
        assertFalse(option.toString().contains("provider-ciphertext"));
        assertFalse(option.toString().contains("mcp-ciphertext"));
    }
}
