package com.local.cicd.build.dto;

import com.local.cicd.git.PushStatus;

public record RetagResponse(String tag, PushStatus status, String message) {
}
