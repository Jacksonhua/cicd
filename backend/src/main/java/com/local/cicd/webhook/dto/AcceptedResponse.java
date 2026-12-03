package com.local.cicd.webhook.dto;

public record AcceptedResponse(boolean accepted, Long buildId, Integer buildNo) {
}
