package com.local.cicd.build;

public enum StageStatus {
    PENDING, RUNNING, SUCCESS, FAILED, SKIPPED, WARNING, CANCELLED;

    public boolean terminal() {
        return this != PENDING && this != RUNNING;
    }
}
