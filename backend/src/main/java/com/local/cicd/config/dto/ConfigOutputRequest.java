package com.local.cicd.config.dto;

import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ConfigOutputRequest(
    @NotBlank @Size(max = 100) String name,
    @NotNull ConfigFormat format,
    ConfigAnchor anchor,
    @NotBlank @Size(max = 300) String targetPath,
    String template,
    @NotNull Boolean enabled,
    @NotNull Integer sort
) {
}
