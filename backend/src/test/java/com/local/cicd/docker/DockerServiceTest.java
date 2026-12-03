package com.local.cicd.docker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.support.DockerStub;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DockerServiceTest {

    private DockerService service(DockerStub stub) {
        return new DockerService(new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, stub.executable())));
    }

    private Path workspaceWithDockerfile() throws IOException {
        Path workspace = Files.createTempDirectory("cicd-ws-");
        Files.writeString(workspace.resolve("Dockerfile"), "FROM scratch\n", StandardCharsets.UTF_8);
        return workspace;
    }

    @Test
    void buildPassesTagDockerfileAndContext() throws IOException {
        try (DockerStub stub = DockerStub.create()) {
            Path workspace = workspaceWithDockerfile();
            String dockerfile = workspace.resolve("Dockerfile").toString();
            List<String> log = new ArrayList<>();

            service(stub).build(workspace, dockerfile, "demo:v1.0.0-261201-01", log::add);

            assertThat(stub.invocations()).hasSize(1);
            assertThat(stub.invocations().get(0)).containsExactly(
                "build", "-t", "demo:v1.0.0-261201-01", "-f", dockerfile, ".");
            assertThat(log).anyMatch(line -> line.contains("stub-docker build"));
        }
    }

    @Test
    void loginSendsPasswordOnStdinOnly() {
        try (DockerStub stub = DockerStub.create()) {
            service(stub).login("registry.example.com", "bob", "S3cret-Passw0rd", line -> { });

            assertThat(stub.invocations()).hasSize(1);
            assertThat(stub.invocations().get(0)).containsExactly(
                "login", "registry.example.com", "-u", "bob", "--password-stdin");
            assertThat(stub.flatArgv()).doesNotContain("S3cret-Passw0rd");
            assertThat(stub.stdinValues()).containsExactly("S3cret-Passw0rd");
        }
    }

    @Test
    void pushUsesImageRef() {
        try (DockerStub stub = DockerStub.create()) {
            service(stub).push("registry.example.com/team/demo:v2.1.0-261201-02", line -> { });

            assertThat(stub.invocations().get(0)).containsExactly(
                "push", "registry.example.com/team/demo:v2.1.0-261201-02");
        }
    }

    @Test
    void versionFailsFastWhenDaemonIsDown() {
        try (DockerStub stub = DockerStub.create().failDaemon()) {
            Instant start = Instant.now();

            assertThatThrownBy(() -> service(stub).version(Path.of(".")))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("Cannot connect to the Docker daemon")
                .hasMessageContaining("docker 服务已启动")
                .hasMessageContaining("退出码 1");

            assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(10));
            assertThat(stub.invocations()).hasSize(1);
            assertThat(stub.invocations().get(0)).startsWith("version", "--format");
        }
    }

    @Test
    void versionPassesWhenDaemonAnswers() {
        try (DockerStub stub = DockerStub.create()) {
            service(stub).version(Path.of("."));

            assertThat(stub.invocations().get(0))
                .startsWith("version", "--format")
                .doesNotContain("--version");
        }
    }

    @Test
    void buildFailureCarriesExitCodeAndOutputTail() throws IOException {
        try (DockerStub stub = DockerStub.create().failOnBuild()) {
            Path workspace = workspaceWithDockerfile();

            assertThatThrownBy(() -> service(stub).build(workspace,
                workspace.resolve("Dockerfile").toString(), "demo:v1", line -> { }))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("docker build")
                .hasMessageContaining("退出码 1")
                .hasMessageContaining("failed to solve")
                .satisfies(error -> {
                    DockerException docker = (DockerException) error;
                    assertThat(docker.exitCode()).isEqualTo(1);
                    assertThat(docker.timedOut()).isFalse();
                    assertThat(docker.output()).contains("did not complete successfully");
                });
        }
    }

    @Test
    void rejectsBlankPasswordBeforeInvokingDocker() {
        try (DockerStub stub = DockerStub.create()) {
            assertThatThrownBy(() -> service(stub).login("registry.example.com", "bob", "", l -> { }))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("密码为空");

            assertThat(stub.invocations()).isEmpty();
        }
    }
}
