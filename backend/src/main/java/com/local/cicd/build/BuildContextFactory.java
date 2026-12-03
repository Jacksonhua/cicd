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
            settings, effective, build.getBranch(), build.getCommitSha(), log);
        context.setPomVersion(build.getPomVersion());
        return new BuildExecution(context, log);
    }
}
