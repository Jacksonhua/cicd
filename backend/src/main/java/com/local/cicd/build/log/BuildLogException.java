package com.local.cicd.build.log;

public class BuildLogException extends RuntimeException {

    public BuildLogException(String message) {
        super(message);
    }

    public BuildLogException(String message, Throwable cause) {
        super(message, cause);
    }
}
