package com.local.cicd.common;

public record ApiError(int status, String code, String message) {

    public ApiError {
        message = message == null || message.isBlank() ? "请求失败" : message;
    }
}
