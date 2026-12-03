package com.local.cicd.settings.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/** 全量替换语义：字段为 null = 清空该覆盖，回到约定。 */
public record SettingsRequest(
    @Min(1) @Max(32) Integer maxConcurrentBuilds,
    @Min(1) @Max(3650) Integer logRetentionDays,
    @Min(1) @Max(100) Integer workspaceRetention,
    @Size(max = 300) String serverBaseUrl,
    @Size(max = 64) String tagTimezone
) {
}
