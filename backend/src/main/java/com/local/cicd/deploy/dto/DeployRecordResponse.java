package com.local.cicd.deploy.dto;

import com.local.cicd.deploy.DeployRecord;
import com.local.cicd.deploy.DeployStatus;
import java.time.LocalDateTime;

public record DeployRecordResponse(
    Long id,
    Long projectId,
    Long buildId,
    String imageRef,
    DeployStatus status,
    String message,
    boolean hasSnapshots,
    LocalDateTime createdAt
) {
    public static DeployRecordResponse from(DeployRecord record) {
        return new DeployRecordResponse(
            record.getId(), record.getProjectId(), record.getBuildId(), record.getImageRef(),
            record.getStatus(), record.getMessage(),
            record.getConfigSnapshot() != null || record.getComposeSnapshot() != null,
            record.getCreatedAt());
    }
}
