package com.local.cicd.retention;

import java.util.List;

public record RetentionReport(int deletedLogs, int deletedWorkspaces, List<String> errors) {

    public RetentionReport {
        errors = List.copyOf(errors);
    }

    public boolean clean() {
        return errors.isEmpty();
    }
}
