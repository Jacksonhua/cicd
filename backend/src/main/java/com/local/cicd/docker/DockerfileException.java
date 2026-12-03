package com.local.cicd.docker;

public class DockerfileException extends RuntimeException {

    public DockerfileException(String message) {
        super(message);
    }

    public DockerfileException(String message, Throwable cause) {
        super(message, cause);
    }
}
