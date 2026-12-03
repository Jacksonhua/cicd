package com.local.cicd.build;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.project.ResolvedProjectSettings;
import java.nio.file.Path;
import org.springframework.stereotype.Component;

@Component
public class EffectiveSettingsFactory {

    private final CicdProperties properties;

    public EffectiveSettingsFactory(CicdProperties properties) {
        this.properties = properties;
    }

    public EffectiveSettings create(ResolvedProjectSettings settings) {
        return create(settings, null);
    }

    public EffectiveSettings create(ResolvedProjectSettings settings, Boolean tagPushOverride) {
        return new EffectiveSettings(
            settings.slug(),
            settings.branch(),
            settings.buildCommand(),
            settings.jarGlob(),
            settings.modulePath(),
            settings.dockerfilePath(),
            settings.composeFileName(),
            settings.imageRepo(),
            tagPushOverride == null ? settings.tagPushEnabled() : tagPushOverride,
            settings.deployEnabled(),
            settings.envName(),
            properties.tagZone(),
            Path.of(properties.home()).toAbsolutePath().normalize(),
            properties.maxConcurrentBuildsOrDefault(),
            properties.logRetentionDaysOrDefault(),
            properties.workspaceRetentionOrDefault());
    }
}
