package com.local.cicd.git;

public class PomVersionException extends RuntimeException {
    public PomVersionException(String message) {
        super(message);
    }

    public PomVersionException(String message, Throwable cause) {
        super(message, cause);
    }
}
