package com.local.cicd.build.log;

import com.local.cicd.build.EffectiveSettingsFactory;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectSettingsResolver;
import org.springframework.stereotype.Component;

@Component
public class BuildLogFactory {

    private final EffectiveSettingsFactory settingsFactory;
    private final SecretMaskerFactory maskerFactory;

    public BuildLogFactory(EffectiveSettingsFactory settingsFactory,
                           SecretMaskerFactory maskerFactory) {
        this.settingsFactory = settingsFactory;
        this.maskerFactory = maskerFactory;
    }

    public FileBuildLog open(Project project, long buildNo) {
        var settings = settingsFactory.create(
            new ProjectSettingsResolver().resolve(project, null));
        return new FileBuildLog(settings.logFile(buildNo), maskerFactory.forProject(project));
    }
}
