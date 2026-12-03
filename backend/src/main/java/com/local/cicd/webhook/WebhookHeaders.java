package com.local.cicd.webhook;

public record WebhookHeaders(String event, String signature256, String deliveryId,
                             String gitlabEventUuid) {
}
