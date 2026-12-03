package com.local.cicd.pipeline.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.docker.DockerException;
import com.local.cicd.docker.DockerService;
import com.local.cicd.docker.DockerfileException;
import com.local.cicd.docker.DockerfileMaterializer;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.StageResult;
import com.local.cicd.build.StageStatus;
import com.local.cicd.project.DockerfileMode;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.support.DockerStub;
import com.local.cicd.support.StageContexts;
import com.local.cicd.support.StageTestLog;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImageStageTest {

    private DockerService docker(DockerStub stub) {
        return new DockerService(new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, stub.executable())));
    }

    private Project project() {
        Project p = new Project();
        p.setName("Demo");
        p.setSlug("demo");
        p.setRepoUrl("https://example.com/demo.git");
        return p;
    }

    private ResolvedProjectSettings settings(String imageRepo) {
        return new ResolvedProjectSettings("demo", "main", "mvn -B clean package",
            "target/*.jar", null, "Dockerfile", "docker-compose.yml", imageRepo, true, true, "prod");
    }

    private Path workspaceWithDockerfile(Path workspace) throws IOException {
        Files.writeString(workspace.resolve("Dockerfile"), "FROM scratch\n", StandardCharsets.UTF_8);
        return workspace;
    }

    @Test
    void buildsImageAndStoresImageRef(@TempDir Path workspace) throws Exception {
        try (DockerStub stub = DockerStub.create()) {
            workspaceWithDockerfile(workspace);
            StageTestLog log = new StageTestLog();
            BuildContext ctx = StageContexts.image(workspace, project(), settings("demo"),
                "v1.2.0-261201-01", log);

            StageResult result = new ImageStage(docker(stub), new DockerfileMaterializer()).run(ctx);

            assertThat(result.status()).isEqualTo(StageStatus.SUCCESS);
            assertThat(ctx.getImageRef()).isEqualTo("demo:v1.2.0-261201-01");
            assertThat(stub.invocations()).hasSize(2);
            assertThat(stub.invocations().get(0)).startsWith("version", "--format");
            assertThat(stub.invocations().get(1)).containsExactly(
                "build", "-t", "demo:v1.2.0-261201-01", "-f",
                workspace.resolve("Dockerfile").toString(), ".");
            assertThat(log.contains("stub-docker build")).isTrue();
        }
    }

    @Test
    void keepsRegistryPrefixFromSettings(@TempDir Path workspace) throws Exception {
        try (DockerStub stub = DockerStub.create()) {
            workspaceWithDockerfile(workspace);
            BuildContext ctx = StageContexts.image(workspace, project(),
                settings("registry.example.com/team/demo"), "v2.1.0-261201-02", new StageTestLog());

            new ImageStage(docker(stub), new DockerfileMaterializer()).run(ctx);

            assertThat(ctx.getImageRef())
                .isEqualTo("registry.example.com/team/demo:v2.1.0-261201-02");
            assertThat(stub.invocations().get(1)).contains(
                "registry.example.com/team/demo:v2.1.0-261201-02");
        }
    }

    @Test
    void failsBeforeBuildWhenDaemonIsDown(@TempDir Path workspace) throws IOException {
        try (DockerStub stub = DockerStub.create().failDaemon()) {
            workspaceWithDockerfile(workspace);
            BuildContext ctx = StageContexts.image(workspace, project(), settings("demo"),
                "v1.2.0-261201-01", new StageTestLog());

            assertThatThrownBy(() -> new ImageStage(docker(stub), new DockerfileMaterializer()).run(ctx))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("Docker daemon 不可用");

            assertThat(stub.invocations()).hasSize(1);
            assertThat(ctx.getImageRef()).isNull();
        }
    }

    @Test
    void failsWhenRepoDockerfileIsMissing(@TempDir Path workspace) {
        try (DockerStub stub = DockerStub.create()) {
            BuildContext ctx = StageContexts.image(workspace, project(), settings("demo"),
                "v1.2.0-261201-01", new StageTestLog());

            assertThatThrownBy(() -> new ImageStage(docker(stub), new DockerfileMaterializer()).run(ctx))
                .isInstanceOf(DockerfileException.class)
                .hasMessageContaining("Dockerfile 不存在");

            assertThat(stub.invocations()).hasSize(1);
            assertThat(stub.flatArgv()).doesNotContain("build");
        }
    }

    @Test
    void overrideModeWritesDockerfileBeforeBuild(@TempDir Path workspace) throws Exception {
        try (DockerStub stub = DockerStub.create()) {
            Files.writeString(workspace.resolve("Dockerfile"), "FROM old\n", StandardCharsets.UTF_8);
            Project project = project();
            project.setDockerfileMode(DockerfileMode.OVERRIDE);
            project.setDockerfileContent("FROM eclipse-temurin:17-jre\nCOPY target/app.jar app.jar\n");
            BuildContext ctx = StageContexts.image(workspace, project, settings("demo"),
                "v1.2.0-261201-01", new StageTestLog());

            new ImageStage(docker(stub), new DockerfileMaterializer()).run(ctx);

            assertThat(Files.readString(workspace.resolve("Dockerfile")))
                .startsWith("FROM eclipse-temurin:17-jre");
            assertThat(stub.invocations().get(1))
                .contains("-f", workspace.resolve("Dockerfile").toString());
        }
    }
}
