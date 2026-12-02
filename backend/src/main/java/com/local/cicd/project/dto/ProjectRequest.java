package com.local.cicd.project.dto;

import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.DockerfileMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ProjectRequest(
    @NotBlank @Size(max = 100) String name,
    @NotBlank @Size(max = 500) String repoUrl,
    Long gitCredentialId,
    @Size(max = 200) String defaultBranch,
    @Size(max = 200) String modulePath,
    @Size(max = 1000) String buildCommand,
    @Size(max = 200) String jarGlob,
    Boolean tagPushEnabled,
    Long registryId,
    @Size(max = 200) String imageName,
    DockerfileMode dockerfileMode,
    String dockerfileContent,
    @Size(max = 300) String dockerfilePath,
    ComposeMode composeMode,
    String composeContent,
    @Size(max = 300) String composePath,
    Boolean deployEnabled,
    @Size(max = 50) String envName
) {
}
