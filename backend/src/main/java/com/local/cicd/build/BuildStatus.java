package com.local.cicd.build;

public enum BuildStatus {
    QUEUED, RUNNING, SUCCESS, FAILED, CANCELLED, INTERRUPTED;

    public boolean terminal() {
        return this != QUEUED && this != RUNNING;
    }
}
