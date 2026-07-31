package com.mutex.recruiter.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmModelDto {
    private String id;
    private Integer inputTokenLimit;
    private Integer outputTokenLimit;
}
