package com.mutex.auth.dto;

import jakarta.validation.constraints.*;

public record SignupRecruiterRequest(
    @NotBlank @Size(min = 2, max = 100) String name,
    @NotBlank @Email String companyEmail,
    @NotBlank @Size(min = 8, max = 100) String password,
    @NotBlank String companyName,
    String companyWebsite
) {}
