package com.local.cicd.project.dto;

import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.DockerfileMode;
import com.local.cicd.project.Project;
import java.time.LocalDateTime;

public record ProjectResponse(
    Long id,
    String name,
    String slug,
    String repoUrl,
    Long gitCredentialId,
    String defaultBranch,
    String modulePath,
    String buildCommand,
    String jarGlob,
    Boolean tagPushEnabled,
    Long registryId,
    String imageName,
    DockerfileMode dockerfileMode,
    String dockerfileContent,
    String dockerfilePath,
    ComposeMode composeMode,
    String composeContent,
    String composePath,
    Boolean deployEnabled,
    String envName,
    LocalDateTime createdAt,
    LocalDateTime updatedAt
) {
    public static ProjectResponse from(Project p) {
        return new ProjectResponse(
            p.getId(), p.getName(), p.getSlug(), p.getRepoUrl(), p.getGitCredentialId(),
            p.getDefaultBranch(), p.getModulePath(), p.getBuildCommand(), p.getJarGlob(),
            p.getTagPushEnabled(), p.getRegistryId(), p.getImageName(),
            p.getDockerfileMode(), p.getDockerfileContent(), p.getDockerfilePath(),
            p.getComposeMode(), p.getComposeContent(), p.getComposePath(),
            p.getDeployEnabled(), p.getEnvName(), p.getCreatedAt(), p.getUpdatedAt());
    }
}
