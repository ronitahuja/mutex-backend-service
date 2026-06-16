package com.mutex.recruiter.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "user_llm_settings")
public class UserLLMSettings {
    @Builder.Default
    private int active = 1;
    @Id
    private String id;
    private String recruiterProjectId;
    private String userEmail;
    private String provider; // openai, anthropic, google, custom
    private String model;
    private String encryptedApiKey;
    private String endpoint; // for custom provider
    private String encryptedSecretKey;
    private List<String> capabilities; // ["text", "action"]
    private Integer maxTokens;
    @Builder.Default
    private boolean screenRecordingEnabled = true;
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();
}
