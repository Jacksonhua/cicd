package com.local.cicd.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.support.ComposeDockerStub;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ComposeServiceTest {

    @TempDir
    Path tmp;

    private ComposeService service(ComposeDockerStub stub) {
        return new ComposeService(
            new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, stub.executable())),
            new ObjectMapper());
    }

    private Path deployDir() throws IOException {
        return Files.createDirectories(tmp.resolve("deploy").resolve("demo"));
    }

    @Test
    void validateRunsConfigQuietInsideDeployDirectory() throws IOException {
        ComposeDockerStub stub = ComposeDockerStub.ok(tmp.resolve("bin-a"));
        Path dir = deployDir();

        CommandResult result = service(stub).validate(dir, "demo", line -> { });

        assertThat(result.success()).isTrue();
        assertThat(stub.args()).containsExactly("compose -p demo config -q");
        assertThat(Path.of(stub.calls().get(0).workDir()).normalize())
            .isEqualTo(dir.toAbsolutePath().normalize());
    }

    @Test
    void validateSurfacesNonZeroExitWithoutThrowing() throws IOException {
        ComposeDockerStub stub = ComposeDockerStub.create(tmp.resolve("bin-b"), 3, List.of());

        CommandResult result = service(stub).validate(deployDir(), "demo", line -> { });

        assertThat(result.success()).isFalse();
        assertThat(result.exitCode()).isEqualTo(3);
    }

    @Test
    void upUsesDetachedModeAndRemoveOrphans() throws IOException {
        ComposeDockerStub stub = ComposeDockerStub.ok(tmp.resolve("bin-c"));

        CommandResult result = service(stub).up(deployDir(), "demo", line -> { });

        assertThat(result.success()).isTrue();
        assertThat(stub.args()).containsExactly("compose -p demo up -d --remove-orphans");
    }

    @Test
    void psParsesOneJsonObjectPerLine() throws IOException {
        ComposeDockerStub stub = ComposeDockerStub.ok(tmp.resolve("bin-d"),
            """
            {"Name":"demo-web-1","Service":"web","State":"running"}""",
            """
            {"Name":"demo-db-1","Service":"db","State":"exited","ExitCode":1}""");

        List<ComposeContainer> containers = service(stub).ps(deployDir(), "demo", line -> { });

        assertThat(stub.args()).containsExactly("compose -p demo ps --format json");
        assertThat(containers).hasSize(2);
        assertThat(containers.get(0).name()).isEqualTo("demo-web-1");
        assertThat(containers.get(0).running()).isTrue();
        assertThat(containers.get(1).running()).isFalse();
        assertThat(containers.get(1).exitCode()).isEqualTo(1);
    }

    @Test
    void psSkipsUnparseableLinesAndKeepsTheRest() throws IOException {
        ComposeDockerStub stub = ComposeDockerStub.ok(tmp.resolve("bin-e"),
            "warning: something odd",
            """
            {"Name":"demo-web-1","Service":"web","State":"running"}""");
        List<String> logged = new ArrayList<>();

        List<ComposeContainer> containers = service(stub).ps(deployDir(), "demo", logged::add);

        assertThat(containers).hasSize(1);
        assertThat(logged).anyMatch(line -> line.contains("跳过"));
    }

    @Test
    void psFailsLoudlyWhenComposeFails() throws IOException {
        ComposeDockerStub stub = ComposeDockerStub.create(tmp.resolve("bin-f"), 1, List.of());

        assertThatThrownBy(() -> service(stub).ps(deployDir(), "demo", line -> { }))
            .isInstanceOf(DeployException.class)
            .hasMessageContaining("ps");
    }

    @Test
    void normalizesNonAsciiSlugIntoAValidComposeProjectName() throws IOException {
        ComposeDockerStub stub = ComposeDockerStub.ok(tmp.resolve("bin-g"));

        service(stub).up(deployDir(), "订单服务", line -> { });

        assertThat(stub.args().get(0)).startsWith("compose -p project-");
        assertThat(stub.args().get(0)).endsWith(" up -d --remove-orphans");
    }

    @Test
    void tailKeepsOnlyTheEndOfTheOutput() {
        assertThat(ComposeService.tail("a".repeat(50), 10)).isEqualTo("a".repeat(10));
        assertThat(ComposeService.tail(null, 10)).isEmpty();
    }
}
