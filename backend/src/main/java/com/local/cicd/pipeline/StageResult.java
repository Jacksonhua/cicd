package com.local.cicd.pipeline;

import com.local.cicd.build.StageStatus;

public record StageResult(StageStatus status, String message) {

    public static StageResult ok() {
        return new StageResult(StageStatus.SUCCESS, null);
    }

    public static StageResult ok(String message) {
        return new StageResult(StageStatus.SUCCESS, message);
    }

    public static StageResult warning(String message) {
        return new StageResult(StageStatus.WARNING, message);
    }

    public static StageResult skipped(String message) {
        return new StageResult(StageStatus.SKIPPED, message);
    }
}
