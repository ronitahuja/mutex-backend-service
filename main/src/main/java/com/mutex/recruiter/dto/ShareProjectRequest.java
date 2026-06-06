package com.mutex.recruiter.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public record ShareProjectRequest(
        @NotEmpty List<@Email String> emails,
        String message
) {
}
