package com.local.cicd.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.exec.ProcessCommandRunner;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DockerStubTest {

    private final ProcessCommandRunner runner = new ProcessCommandRunner();

    @Test
    void recordsArgvAndAppliesMarkerExitCode() {
        try (DockerStub stub = DockerStub.create().failOnPush()) {
            CommandResult build = runner.run(CommandSpec.of(Path.of("."),
                stub.executable(), "build", "-t", "demo:v1", "-f", "Dockerfile", "."), line -> { });
            CommandResult push = runner.run(CommandSpec.of(Path.of("."),
                stub.executable(), "push", "demo:v1"), line -> { });

            assertThat(build.success()).isTrue();
            assertThat(build.output()).contains("stub-docker build");
            assertThat(push.exitCode()).isEqualTo(1);
            assertThat(push.output()).contains("denied");

            assertThat(stub.invocations()).hasSize(2);
            assertThat(stub.invocations().get(0))
                .containsExactly("build", "-t", "demo:v1", "-f", "Dockerfile", ".");
            assertThat(stub.invocations().get(1)).containsExactly("push", "demo:v1");
        }
    }

    @Test
    void recordsStdinSeparatelyFromArgv() {
        try (DockerStub stub = DockerStub.create()) {
            List<String> lines = new ArrayList<>();
            runner.run(CommandSpec.of(Path.of("."), stub.executable(),
                "login", "registry.example.com", "-u", "bob", "--password-stdin")
                .withStdin("S3cret-Passw0rd"), lines::add);

            assertThat(stub.invocations().get(0))
                .containsExactly("login", "registry.example.com", "-u", "bob", "--password-stdin");
            assertThat(stub.flatArgv()).doesNotContain("S3cret-Passw0rd");
            assertThat(stub.stdinValues()).containsExactly("S3cret-Passw0rd");
        }
    }

    @Test
    void healthyClearsMarkers() {
        try (DockerStub stub = DockerStub.create().failDaemon().healthy()) {
            assertThat(runner.run(CommandSpec.of(Path.of("."), stub.executable(), "version"), l -> { })
                .success()).isTrue();
        }
    }
}
