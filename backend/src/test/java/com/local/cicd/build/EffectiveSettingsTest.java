package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.exec.ToolProperties;
import java.nio.file.Path;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class EffectiveSettingsTest {

    private final EffectiveSettingsFactory factory = new EffectiveSettingsFactory(
        new CicdProperties("/srv/cicd", "KEY", "UTC", 3, 14, 2,
            "https://ci.example.com", new ToolProperties(null, null, null)));

    private com.local.cicd.project.ResolvedProjectSettings resolved() {
        return new com.local.cicd.project.ResolvedProjectSettings(
            "demo", "main", "mvn -B clean package", "target/*.jar", "service-a",
            "Dockerfile", "docker-compose.yml", "registry.example.com/team/demo",
            true, true, "prod");
    }

    @Test
    void mergesGlobalConfigIntoSettings() {
        EffectiveSettings settings = factory.create(resolved(), null);

        assertThat(settings.slug()).isEqualTo("demo");
        assertThat(settings.buildCommand()).isEqualTo("mvn -B clean package");
        assertThat(settings.tagZone()).isEqualTo(ZoneId.of("UTC"));
        assertThat(settings.maxConcurrentBuilds()).isEqualTo(3);
        assertThat(settings.logRetentionDays()).isEqualTo(14);
        assertThat(settings.workspaceRetention()).isEqualTo(2);
        assertThat(settings.tagPushEnabled()).isTrue();
    }

    @Test
    void buildLevelOverrideWinsForTagPush() {
        assertThat(factory.create(resolved(), Boolean.FALSE).tagPushEnabled()).isFalse();
        assertThat(factory.create(resolved(), Boolean.TRUE).tagPushEnabled()).isTrue();
    }

    @Test
    void derivesAllPathsFromHome() {
        EffectiveSettings settings = factory.create(resolved(), null);
        Path home = Path.of("/srv/cicd").toAbsolutePath().normalize();

        assertThat(settings.workspace(12L)).isEqualTo(home.resolve("workspaces/demo/12"));
        assertThat(settings.deployDir()).isEqualTo(home.resolve("deploy/demo"));
        assertThat(settings.mirrorDir()).isEqualTo(home.resolve("repos/demo.git"));
        assertThat(settings.logFile(12L)).isEqualTo(home.resolve("logs/demo/12.log"));
    }

    @Test
    void dayUsesConfiguredTimezone() {
        assertThat(factory.create(resolved(), null).tagZone()).isEqualTo(ZoneId.of("UTC"));
        assertThat(factory.create(resolved(), null).day()).hasSize(6);
    }
}
