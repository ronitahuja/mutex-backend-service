package com.mutex.ai.dto;

/**
 * Structured SSE payload that preserves whitespace-prefixed LLM tokens.
 */
public record ChatStreamChunk(String content) {
}
