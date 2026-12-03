package com.local.cicd.build;

import com.local.cicd.build.dto.RetagResponse;
import com.local.cicd.common.ApiException;
import com.local.cicd.git.CloneResult;
import com.local.cicd.git.GitAuth;
import com.local.cicd.git.GitService;
import com.local.cicd.git.TagOutcome;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import org.springframework.stereotype.Service;

@Service
public class RetagService {

    private final BuildService buildService;
    private final ProjectService projectService;
    private final ProjectSettingsResolver settingsResolver;
    private final GitService gitService;
    private final GitAuthProvider gitAuthProvider;

    public RetagService(BuildService buildService, ProjectService projectService,
                        ProjectSettingsResolver settingsResolver, GitService gitService,
                        GitAuthProvider gitAuthProvider) {
        this.buildService = buildService;
        this.projectService = projectService;
        this.settingsResolver = settingsResolver;
        this.gitService = gitService;
        this.gitAuthProvider = gitAuthProvider;
    }

    public RetagResponse retag(long buildId) {
        Build build = buildService.get(buildId);
        if (build.getTagName() == null || build.getTagName().isBlank()) {
            throw ApiException.conflict("BUILD_NOT_TAGGED", "构建尚未生成 tag: " + buildId);
        }
        Project project = projectService.get(build.getProjectId());
        ResolvedProjectSettings settings = settingsResolver.resolve(project, null);
        GitAuth auth = gitAuthProvider.forProject(project);

        CloneResult clone = gitService.prepareWorkspace(build.getBuildNo(), project.getSlug(),
            project.getRepoUrl(), build.getCommitSha(), settings.modulePath(), auth);

        if (!gitService.listTags(clone.workspace()).contains(build.getTagName())) {
            gitService.createAnnotatedTag(clone.workspace(), build.getTagName(),
                "build #" + build.getBuildNo());
        }

        TagOutcome outcome = gitService.pushTagWithDetails(clone.workspace(),
            build.getTagName(), auth);
        return new RetagResponse(build.getTagName(), outcome.status().name(), outcome.message());
    }
}
