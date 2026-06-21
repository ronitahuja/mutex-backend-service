package com.mutex.project.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmOption {
    private String id;
    private String provider; // OPENAI, GEMINI, CLAUDE
    private String model;
    
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String apiKey;
    
    private Double temperature;
    private String systemPrompt;
    private String skillS3Key;
    private String mcpConfig;
}
