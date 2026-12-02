package com.local.cicd.variable.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record VariableRequest(
    @NotBlank @Size(max = 200) String key,
    @NotNull String value,
    @NotNull Boolean isSecret,
    @Size(max = 500) String remark
) {
}
