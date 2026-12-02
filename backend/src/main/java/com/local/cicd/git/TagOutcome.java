package com.local.cicd.git;

public record TagOutcome(String tag, PushStatus status, String message) {
}
