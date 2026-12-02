package com.local.cicd.exec;

import java.time.Duration;

public record CommandResult(int exitCode, boolean timedOut, Duration duration, String output) {

    public boolean success() {
        return exitCode == 0 && !timedOut;
    }
}
