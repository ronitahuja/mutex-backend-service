package com.mutex.auth.dto;

import jakarta.validation.constraints.*;
import java.time.LocalDate;

public record SignupPracticeRequest(
    @NotBlank @Size(min = 2, max = 100) String name,
    @NotBlank @Email String email,
    @NotBlank @Size(min = 8, max = 100) String password,
    String college,
    LocalDate dob,
    Integer passoutYear,
    String currentCompany,
    String linkedinProfile
) {}
