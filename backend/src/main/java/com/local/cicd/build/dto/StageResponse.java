package com.local.cicd.build.dto;

import com.local.cicd.build.BuildStage;
import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import java.time.LocalDateTime;

public record StageResponse(
    StageType stage,
    StageStatus status,
    Integer exitCode,
    String message,
    LocalDateTime startedAt,
    LocalDateTime finishedAt
) {
    public static StageResponse from(BuildStage stage) {
        return new StageResponse(stage.getStage(), stage.getStatus(), stage.getExitCode(),
            stage.getMessage(), stage.getStartedAt(), stage.getFinishedAt());
    }
}
