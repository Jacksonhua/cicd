package com.local.cicd.webhook;

public record WebhookEvent(String branch, String commitSha, String commitMessage,
                           String pusher, boolean deleted) {
}
