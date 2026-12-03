package com.local.cicd.deploy.dto;

import jakarta.validation.constraints.NotNull;

public record RedeployRequest(@NotNull Long buildId) {
}
