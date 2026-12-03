package com.local.cicd.deploy;

public enum DeployStatus {
    /** PREPARE 写完快照，等 DEPLOY */
    PREPARED,
    SUCCESS,
    WARNING,
    FAILED,
    SKIPPED
}
