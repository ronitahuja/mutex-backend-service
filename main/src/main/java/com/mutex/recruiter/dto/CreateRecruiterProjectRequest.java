package com.mutex.recruiter.dto;

import com.mutex.project.model.LlmOption;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

public record CreateRecruiterProjectRequest(
        @NotBlank
        @Size(max = 160)
        String name,

        @Size(max = 5_000)
        String description,

        @Size(max = 200)
        String projectId,

        @Size(max = 1_024)
        String dockerFilePath,

        @Size(max = 500_000)
        String readme,

        @Size(max = 40)
        String difficulty,

        @Size(max = 50)
        List<@NotBlank @Size(max = 64) String> tags,

        @Size(max = 25)
        List<@NotBlank @Size(max = 64) String> languages,

        @Size(max = 80)
        String category,

        @Size(max = 1_024)
        String projectArchiveKey,

        @Min(0)
        @Max(1_440)
        int estimatedMinutes,

        @Size(max = 100)
        Map<String, Object> testCases,

        @Size(max = 20)
        List<@Valid LlmOption> llmOptions,

        @Size(max = 131_072)
        String environmentFile,

        @Size(max = 20)
        String status
) {
}
