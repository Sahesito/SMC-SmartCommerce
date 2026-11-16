package com.smartcommerce.identity.access;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record CreateUserRequest(
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Size(max = 150) String fullName,
        @NotBlank @Size(min = 10, max = 72) String password,
        @NotBlank @Size(max = 50) String roleCode,
        UUID branchId) {
}