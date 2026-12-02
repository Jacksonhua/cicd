package com.local.cicd.project;

public record ResolvedProjectSettings(
    String slug,
    String branch,
    String buildCommand,
    String jarGlob,
    String modulePath,
    String dockerfilePath,
    String composeFileName,
    String imageRepo,
    boolean tagPushEnabled,
    boolean deployEnabled,
    String envName
) {
}
