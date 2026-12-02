package com.local.cicd.registry.dto;

import com.local.cicd.registry.CredentialType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CredentialRequest(
    @NotBlank @Size(max = 100) String name,
    @NotNull CredentialType type,
    @Size(max = 200) String username,
    @NotBlank String secret
) {
}
