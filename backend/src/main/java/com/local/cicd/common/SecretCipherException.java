package com.local.cicd.common;

public class SecretCipherException extends RuntimeException {
    public SecretCipherException(String message, Throwable cause) {
        super(message, cause);
    }

    public SecretCipherException(String message) {
        super(message);
    }
}
