package com.local.cicd.build.dto;

import com.local.cicd.build.Build;
import com.local.cicd.build.BuildStatus;
import com.local.cicd.build.StageType;
import com.local.cicd.build.TriggerType;
import java.time.LocalDateTime;
import java.util.List;

public record BuildResponse(
    Long id,
    Long projectId,
    String projectSlug,
    Integer buildNo,
    BuildStatus status,
    TriggerType triggerType,
    String triggerBy,
    String branch,
    String commitSha,
    String commitSubject,
    String pomVersion,
    String tagName,
    String imageRef,
    StageType currentStage,
    StageType errorStage,
    String errorMessage,
    String logPath,
    LocalDateTime startedAt,
    LocalDateTime finishedAt,
    Long durationMs,
    List<StageResponse> stages
) {

    public static BuildResponse of(Build build, List<StageResponse> stages, String projectSlug) {
        return new BuildResponse(
            build.getId(),
            build.getProjectId(),
            projectSlug,
            build.getBuildNo(),
            build.getStatus(),
            build.getTriggerType(),
            build.getTriggerBy(),
            build.getBranch(),
            build.getCommitSha(),
            build.getCommitMessage(),
            build.getPomVersion(),
            build.getTagName(),
            build.getImageRef(),
            build.getCurrentStage(),
            build.getErrorStage(),
            build.getErrorMessage(),
            build.getLogPath(),
            build.getStartedAt(),
            build.getFinishedAt(),
            build.getDurationMs(),
            stages == null ? List.of() : stages);
    }
}
