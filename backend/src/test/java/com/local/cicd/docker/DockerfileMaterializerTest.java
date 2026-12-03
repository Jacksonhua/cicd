package com.local.cicd.docker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.common.ApiException;
import com.local.cicd.project.DockerfileMode;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DockerfileMaterializerTest {

    private final DockerfileMaterializer materializer = new DockerfileMaterializer();

    private Project project(DockerfileMode mode, String content) {
        Project p = new Project();
        p.setName("Demo");
        p.setSlug("demo");
        p.setRepoUrl("https://example.com/demo.git");
        p.setDockerfileMode(mode);
        p.setDockerfileContent(content);
        return p;
    }

    private ResolvedProjectSettings settings(String dockerfilePath) {
        return new ResolvedProjectSettings("demo", "main", "mvn -B clean package",
            "target/*.jar", null, dockerfilePath, "docker-compose.yml", "demo", true, true, "prod");
    }

    @Test
    void repoModeUsesExistingDockerfile(@TempDir Path workspace) throws IOException {
        Path dockerfile = workspace.resolve("Dockerfile");
        Files.writeString(dockerfile, "FROM scratch\n", StandardCharsets.UTF_8);

        String resolved = materializer.materialize(workspace,
            project(null, null), settings("Dockerfile"));

        assertThat(resolved).isEqualTo(dockerfile.toAbsolutePath().normalize().toString());
        assertThat(Files.readString(dockerfile)).isEqualTo("FROM scratch\n");
    }

    @Test
    void repoModeFailsWithActionableMessageWhenMissing(@TempDir Path workspace) {
        assertThatThrownBy(() -> materializer.materialize(workspace,
            project(DockerfileMode.REPO, null), settings("Dockerfile")))
            .isInstanceOf(DockerfileException.class)
            .hasMessageContaining("Dockerfile 不存在")
            .hasMessageContaining("OVERRIDE")
            .hasMessageContaining(workspace.resolve("Dockerfile").toString());
    }

    @Test
    void overrideModeOverwritesRepoFileAndNormalizesLineEndings(@TempDir Path workspace)
        throws IOException {
        Path dockerfile = workspace.resolve("Dockerfile");
        Files.writeString(dockerfile, "FROM old\n", StandardCharsets.UTF_8);

        String resolved = materializer.materialize(workspace,
            project(DockerfileMode.OVERRIDE,
                "FROM eclipse-temurin:17-jre\r\nCOPY target/app.jar app.jar\r\n"),
            settings("Dockerfile"));

        assertThat(resolved).isEqualTo(dockerfile.toAbsolutePath().normalize().toString());
        assertThat(Files.readString(dockerfile))
            .isEqualTo("FROM eclipse-temurin:17-jre\nCOPY target/app.jar app.jar\n");
        assertThat(Files.readString(dockerfile)).doesNotContain("\r");
    }

    @Test
    void overrideModeCreatesMissingParentDirectory(@TempDir Path workspace) throws IOException {
        String resolved = materializer.materialize(workspace,
            project(DockerfileMode.OVERRIDE, "FROM scratch\n"), settings("build/Dockerfile"));

        assertThat(Path.of(resolved)).isRegularFile();
        assertThat(resolved).isEqualTo(
            workspace.resolve("build").resolve("Dockerfile").toAbsolutePath().normalize().toString());
    }

    @Test
    void overrideModeRejectsBlankContent(@TempDir Path workspace) {
        assertThatThrownBy(() -> materializer.materialize(workspace,
            project(DockerfileMode.OVERRIDE, "   "), settings("Dockerfile")))
            .isInstanceOf(DockerfileException.class)
            .hasMessageContaining("dockerfile_content 为空");
    }

    @Test
    void rejectsPathEscapingWorkspace(@TempDir Path workspace) {
        assertThatThrownBy(() -> materializer.materialize(workspace,
            project(null, null), settings("../outside/Dockerfile")))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("越界");
    }
}
