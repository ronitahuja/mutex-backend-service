package com.mutex.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SignupRecruiterRequest(
        @NotBlank @Size(min = 2, max = 100) String name,
        @NotBlank @Email String companyEmail,
        @NotBlank @Size(min = 8, max = 100) String password,
        @NotBlank String companyName,
        String companyWebsite
) {
}
