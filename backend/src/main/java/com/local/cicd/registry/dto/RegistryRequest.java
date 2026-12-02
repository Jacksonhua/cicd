package com.local.cicd.registry.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegistryRequest(
    @NotBlank @Size(max = 100) String name,
    @NotBlank @Size(max = 300) String host,
    @Size(max = 200) String namespace,
    @NotBlank @Size(max = 200) String username,
    @NotBlank String password
) {
}
