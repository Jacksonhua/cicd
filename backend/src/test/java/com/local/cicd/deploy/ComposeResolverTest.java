package com.local.cicd.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.common.ApiException;
import com.local.cicd.config.ConfigRenderException;
import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.Project;
import com.local.cicd.variable.RenderedVariable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ComposeResolverTest {

    @TempDir
    Path workspace;

    private final ComposeResolver resolver = new ComposeResolver();

    private Project repoProject() {
        Project p = new Project();
        p.setName("Demo");
        p.setSlug("demo");
        p.setRepoUrl("https://example.com/demo.git");
        p.setComposeMode(ComposeMode.REPO);
        return p;
    }

    private void write(String name, String content) throws IOException {
        Path file = workspace.resolve(name);
        Files.createDirectories(file.getParent() == null ? workspace : file.getParent());
        Files.writeString(file, content);
    }

    @Test
    void prefersDockerComposeYml() throws IOException {
        write("docker-compose.yml", "services:\n  a:\n    image: a:1\n");
        write("compose.yml", "services:\n  b:\n    image: b:1\n");

        ComposeSource source = resolver.resolve(repoProject(), workspace, List.of());

        assertThat(source.origin()).isEqualTo("docker-compose.yml");
        assertThat(source.content()).contains("image: a:1");
        assertThat(source.fromOverride()).isFalse();
    }

    @Test
    void fallsBackToComposeYml() throws IOException {
        write("compose.yml", "services:\n  b:\n    image: b:1\n");

        assertThat(resolver.resolve(repoProject(), workspace, List.of()).origin())
            .isEqualTo("compose.yml");
    }

    @Test
    void fallsBackToDockerComposeYaml() throws IOException {
        write("docker-compose.yaml", "services:\n  c:\n    image: c:1\n");

        assertThat(resolver.resolve(repoProject(), workspace, List.of()).origin())
            .isEqualTo("docker-compose.yaml");
    }

    @Test
    void explicitComposePathWins() throws IOException {
        write("deploy/compose.yml", "services:\n  d:\n    image: d:1\n");
        write("docker-compose.yml", "services:\n  a:\n    image: a:1\n");
        Project project = repoProject();
        project.setComposePath("deploy/compose.yml");

        ComposeSource source = resolver.resolve(project, workspace, List.of());

        assertThat(source.origin()).isEqualTo("deploy/compose.yml");
        assertThat(source.content()).contains("image: d:1");
    }

    @Test
    void failsWhenNoCandidateExists() {
        assertThatThrownBy(() -> resolver.resolve(repoProject(), workspace, List.of()))
            .isInstanceOf(DeployException.class)
            .hasMessageContaining("docker-compose.yml")
            .hasMessageContaining("compose.yml")
            .hasMessageContaining("docker-compose.yaml");
    }

    @Test
    void failsWhenWorkspaceMissing() {
        Project project = repoProject();
        project.setComposePath("docker-compose.yml");

        assertThatThrownBy(() -> resolver.resolve(project, null, List.of()))
            .isInstanceOf(DeployException.class)
            .hasMessageContaining("工作区");
    }

    @Test
    void rejectsComposePathEscapingWorkspace() {
        Project project = repoProject();
        project.setComposePath("../outside.yml");

        assertThatThrownBy(() -> resolver.resolve(project, workspace, List.of()))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("越界");
    }

    @Test
    void overrideSubstitutesDoubleBraceAndKeepsDollarPlaceholders() {
        Project project = repoProject();
        project.setComposeMode(ComposeMode.OVERRIDE);
        project.setComposeContent("""
            services:
              web:
                image: {{image.repo}}:${TAG}
                environment:
                  DB_PASSWORD: ${DB_PASSWORD}
                  PORT: "{{app.port}}"
            """);

        ComposeSource source = resolver.resolve(project, null, List.of(
            new RenderedVariable("image.repo", "team/demo", false),
            new RenderedVariable("app.port", "8080", false)));

        assertThat(source.content()).contains("image: team/demo:${TAG}");
        assertThat(source.content()).contains("DB_PASSWORD: ${DB_PASSWORD}");
        assertThat(source.content()).contains("PORT: \"8080\"");
        assertThat(source.fromOverride()).isTrue();
    }

    @Test
    void overrideWithBlankContentFails() {
        Project project = repoProject();
        project.setComposeMode(ComposeMode.OVERRIDE);
        project.setComposeContent("   ");

        assertThatThrownBy(() -> resolver.resolve(project, null, List.of()))
            .isInstanceOf(DeployException.class)
            .hasMessageContaining("composeContent");
    }

    @Test
    void overrideWithUnknownPlaceholderFails() {
        Project project = repoProject();
        project.setComposeMode(ComposeMode.OVERRIDE);
        project.setComposeContent("image: {{image.repo}}");

        assertThatThrownBy(() -> resolver.resolve(project, null, List.of()))
            .isInstanceOf(ConfigRenderException.class)
            .hasMessageContaining("image.repo");
    }
}
