package com.mutex.project.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class LlmOption {
    @Size(max = 200)
    private String id;

    @Size(max = 40)
    private String provider; // OPENAI, OPENROUTER, GEMINI, CLAUDE

    @Size(max = 300)
    private String model;
    
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @ToString.Exclude
    @Size(max = 16_384)
    private String apiKey;

    @JsonIgnore
    @ToString.Exclude
    private String encryptedApiKey;
    
    @DecimalMin("0.0")
    @DecimalMax("2.0")
    private Double temperature;

    /** Exactly one mode: "text" or "action". Action also supports text responses. */
    @Size(max = 2)
    private List<String> capabilities;

    @Positive
    @Max(1_000_000)
    private Integer inputTokenLimit;

    @Positive
    @Max(1_000_000)
    private Integer outputTokenLimit;

    @Size(max = 8_000)
    private String systemPrompt;

    @Size(max = 1_024)
    private String skillArchiveKey;

    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @ToString.Exclude
    @Size(max = 131_072)
    private String mcpConfig;

    @JsonIgnore
    @ToString.Exclude
    private String encryptedMcpConfig;

    @Size(max = 200)
    private String mcpServerId;

    @Size(max = 100)
    private List<@NotBlank @Size(max = 200) String> allowedTools;

    @JsonProperty(
            value = "credentialConfigured",
            access = JsonProperty.Access.READ_ONLY)
    public boolean isCredentialConfigured() {
        return encryptedApiKey != null && !encryptedApiKey.isBlank();
    }

    @JsonProperty(
            value = "toolConnectionConfigured",
            access = JsonProperty.Access.READ_ONLY)
    public boolean isToolConnectionConfigured() {
        return (mcpServerId != null && !mcpServerId.isBlank())
                || (encryptedMcpConfig != null
                        && !encryptedMcpConfig.isBlank());
    }
}
