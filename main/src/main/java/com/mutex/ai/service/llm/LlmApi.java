package com.mutex.ai.service.llm;

import reactor.core.publisher.Flux;
import java.util.List;
import java.util.Map;

public interface LlmApi {
    Flux<LlmMessageChunk> streamChat(
            List<Map<String, Object>> messages,
            String systemPrompt,
            String model,
            Double temperature,
            List<Map<String, Object>> tools,
            Integer maxOutputTokens);
}
