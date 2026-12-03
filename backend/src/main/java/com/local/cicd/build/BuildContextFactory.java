package com.local.cicd.build;

import com.local.cicd.build.log.BuildLogFactory;
import com.local.cicd.build.log.FileBuildLog;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.registry.RegistryView;
import org.springframework.stereotype.Component;

@Component
public class BuildContextFactory {

    private final ProjectService projectService;
    private final ProjectSettingsResolver settingsResolver;
    private final RegistryRepository registries;
    private final EffectiveSettingsFactory effectiveFactory;
    private final BuildLogFactory logFactory;
    private final BuildRunOptions runOptions;

    public BuildContextFactory(ProjectService projectService,
                               ProjectSettingsResolver settingsResolver,
                               RegistryRepository registries,
                               EffectiveSettingsFactory effectiveFactory,
                               BuildLogFactory logFactory,
                               BuildRunOptions runOptions) {
        this.projectService = projectService;
        this.settingsResolver = settingsResolver;
        this.registries = registries;
        this.effectiveFactory = effectiveFactory;
        this.logFactory = logFactory;
        this.runOptions = runOptions;
    }

    public BuildExecution create(Build build) {
        Project project = projectService.get(build.getProjectId());
        RegistryView registryView = project.getRegistryId() == null ? null
            : registries.findById(project.getRegistryId())
                .map(registry -> new RegistryView(registry.getHost(), registry.getNamespace()))
                .orElse(null);
        ResolvedProjectSettings settings = settingsResolver.resolve(project, registryView);
        EffectiveSettings effective = effectiveFactory.create(settings, runOptions.tagPush(build.getId()));
        FileBuildLog log = logFactory.open(project, build.getBuildNo());

        BuildContext context = new BuildContext(build.getId(), build.getBuildNo(), project,
            settings, effective,
            triggerBranch(build.getBranch(), project.getDefaultBranch(), settings.branch()),
            build.getCommitSha(), log);
        context.setPomVersion(build.getPomVersion());
        return new BuildExecution(context, log);
    }

    /**
     * {@code build.branch} 是展示用的已解析分支（未指定时被默认成 main）。约定默认值不能当成
     * 固定 ref 传给 GitService，否则「仓库只有 master」的情况永远克隆失败。项目显式配置了
     * default_branch 时保留解析值；未配置且分支就是约定值时还原成 null，交给 main → master 回落。
     */
    static String triggerBranch(String buildBranch, String projectDefaultBranch, String resolvedBranch) {
        if (buildBranch == null || buildBranch.isBlank()) {
            return null;
        }
        String trimmed = buildBranch.trim();
        boolean projectUnconfigured = projectDefaultBranch == null || projectDefaultBranch.isBlank();
        if (projectUnconfigured && trimmed.equals(resolvedBranch)) {
            return null;
        }
        return trimmed;
    }
}
