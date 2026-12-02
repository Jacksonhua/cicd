package com.local.cicd.exec;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CommandResolverTest {

    private static final boolean WINDOWS =
        System.getProperty("os.name").toLowerCase().contains("win");

    @Test
    void usesPlatformDefaultsWhenNotConfigured() {
        CommandResolver resolver = new CommandResolver(new ToolProperties(null, null, null));

        assertThat(resolver.git()).isEqualTo("git");
        assertThat(resolver.docker()).isEqualTo("docker");
        assertThat(resolver.mvn()).isEqualTo(WINDOWS ? "mvn.cmd" : "mvn");
    }

    @Test
    void configuredPathWins() {
        CommandResolver resolver = new CommandResolver(new ToolProperties(
            " C:/tools/git.exe ", "C:/tools/mvn.cmd", "C:/tools/docker.exe"));

        assertThat(resolver.git()).isEqualTo("C:/tools/git.exe");
        assertThat(resolver.mvn()).isEqualTo("C:/tools/mvn.cmd");
        assertThat(resolver.docker()).isEqualTo("C:/tools/docker.exe");
    }

    @Test
    void blankConfigurationFallsBack() {
        CommandResolver resolver = new CommandResolver(new ToolProperties("  ", null, ""));

        assertThat(resolver.git()).isEqualTo("git");
        assertThat(resolver.docker()).isEqualTo("docker");
        assertThat(resolver.mvn()).isEqualTo(WINDOWS ? "mvn.cmd" : "mvn");
    }
}
