package com.mutex.ai.service.llm;

import lombok.Data;

@Data
public class LlmMessageChunk {
    private String content;
    private String toolCallId;
    private String toolCallName;
    private String toolCallArgs;
    private Integer inputTokens;
    private Integer outputTokens;

    public boolean isToolCall() {
        return toolCallName != null || toolCallArgs != null;
    }
}
