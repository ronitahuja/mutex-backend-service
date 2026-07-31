package com.mutex.recruiter.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.ToString;

@Data
public class FetchModelsRequest {
    @NotBlank
    @jakarta.validation.constraints.Size(max = 40)
    private String provider;

    @NotBlank
    @jakarta.validation.constraints.Size(max = 16_384)
    @ToString.Exclude
    private String apiKey;

    @jakarta.validation.constraints.Size(max = 2_048)
    private String endpoint;
}
