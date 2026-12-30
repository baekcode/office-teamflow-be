package com.teamflow.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** email·name은 앞뒤 공백을 지운 값으로 검증한다. */
public record SignupRequest(
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Size(min = 8, max = 64) String password,
        @NotBlank @Size(max = 50) String name
) {
    public SignupRequest {
        email = email == null ? null : email.strip();
        name = name == null ? null : name.strip();
    }
}
