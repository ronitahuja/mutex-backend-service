package com.mutex.recruiter.dto;

import lombok.Data;

@Data
public class FetchModelsRequest {
    private String provider;
    private String apiKey;
    private String endpoint;
}
