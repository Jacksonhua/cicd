package com.local.cicd.common;

public record ApiError(int status, String code, String message) {
}
