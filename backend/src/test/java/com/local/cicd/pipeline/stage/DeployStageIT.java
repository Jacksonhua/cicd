package com.local.cicd.pipeline.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.local.cicd.build.EffectiveSettingsFactory;
import com.local.cicd.build.StageStatus;
import com.local.cicd.deploy.ComposeContainer;
import com.local.cicd.deploy.ComposeService;
import com.local.cicd.deploy.DeployException;
import com.local.cicd.deploy.DeployRecord;
import com.local.cicd.deploy.DeployRecordRepository;
import com.local.cicd.deploy.DeployRecordService;
import com.local.cicd.deploy.DeployStatus;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.OutputSink;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.StageResult;
import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.support.BuildFixture;
import com.local.cicd.support.ComposeDockerStub;
import com.local.cicd.support.RecordingBuildLog;
import com.local.cicd.support.TestProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class DeployStageIT extends AbstractIntegrationTest {

    @Autowired
    ProjectService projectService;

    @Autowired
    DeployRecordRepository deployRecordRepository;

    @Autowired
    JdbcTemplate jdbc;

    @TempDir
    Path home;

    private DeployStage stage(ComposeDockerStub stub) {
        return new DeployStage(
            new ComposeService(
                new ProcessCommandRunner(),
                new CommandResolver(new ToolProperties(null, null, stub.executable())),
                new ObjectMapper()),
            new DeployRecordService(deployRecordRepository, projectService),
            Duration.ZERO);
    }

    private Project createProject(String name, boolean deployEnabled) {
        return projectService.create(new ProjectRequest(
            name, "https://example.com/demo.git", null, "main", null, null, null,
            false, null, null, null, null, null,
            ComposeMode.REPO, null, null, deployEnabled, null));
    }

    private BuildContext context(Project project, long buildId, Path deployDir) throws IOException {
        ResolvedProjectSettings settings = new ProjectSettingsResolver().resolve(project, null);
        Files.createDirectories(deployDir);
        Files.writeString(deployDir.resolve("docker-compose.yml"), "services:\n  web:\n    image: demo:1\n");
        BuildContext ctx = new BuildContext(buildId, 1L, project, settings,
            new EffectiveSettingsFactory(TestProperties.at(home)).create(settings),
            "main", "0".repeat(40), new RecordingBuildLog(home));
        ctx.setDeployDir(deployDir);
        ctx.setImageRef("demo:1");
        return ctx;
    }

    private DeployRecord only(long projectId) {
        List<DeployRecord> records = deployRecordRepository.findByProjectIdOrderByIdDesc(projectId);
        assertThat(records).hasSize(1);
        return records.get(0);
    }

    @Test
    void skipsWhenDeployDisabledAndNeverCallsDocker() throws Exception {
        Project project = createProject("Deploy Off", false);
        long buildId = BuildFixture.insert(jdbc, project.getId(), 1L, "deploy-off:1");
        ComposeDockerStub stub = ComposeDockerStub.ok(home.resolve("bin-off"));
        BuildContext ctx = context(project, buildId, home.resolve("deploy/deploy-off"));

        StageResult result = stage(stub).run(ctx);

        assertThat(result.status()).isEqualTo(StageStatus.SKIPPED);
        assertThat(stub.calls()).isEmpty();
        assertThat(only(project.getId()).getStatus()).isEqualTo(DeployStatus.SKIPPED);
    }

    @Test
    void reportsSuccessWhenAllContainersAreRunning() throws Exception {
        Project project = createProject("Deploy Good", true);
        long buildId = BuildFixture.insert(jdbc, project.getId(), 2L, "deploy-good:1");
        ComposeDockerStub stub = ComposeDockerStub.ok(home.resolve("bin-good"),
            """
            {"Name":"deploy-good-web-1","Service":"web","State":"running"}""");
        BuildContext ctx = context(project, buildId, home.resolve("deploy/deploy-good"));

        StageResult result = stage(stub).run(ctx);

        assertThat(result.status()).isEqualTo(StageStatus.SUCCESS);
        assertThat(stub.args()).containsExactly(
            "compose -p deploy-good up -d --remove-orphans",
            "compose -p deploy-good ps --format json");
        DeployRecord record = only(project.getId());
        assertThat(record.getStatus()).isEqualTo(DeployStatus.SUCCESS);
        assertThat(record.getMessage()).contains("1 个容器");
    }

    @Test
    void warnsAndRecordsContainerNamesWhenAContainerIsNotRunning() throws Exception {
        Project project = createProject("Deploy Warn", true);
        long buildId = BuildFixture.insert(jdbc, project.getId(), 3L, "deploy-warn:1");
        ComposeDockerStub stub = ComposeDockerStub.ok(home.resolve("bin-warn"),
            """
            {"Name":"deploy-warn-web-1","Service":"web","State":"running"}""",
            """
            {"Name":"deploy-warn-db-1","Service":"db","State":"exited","ExitCode":137}""");
        BuildContext ctx = context(project, buildId, home.resolve("deploy/deploy-warn"));

        StageResult result = stage(stub).run(ctx);

        assertThat(result.status()).isEqualTo(StageStatus.WARNING);
        assertThat(result.message()).contains("deploy-warn-db-1").contains("exit=137");
        DeployRecord record = only(project.getId());
        assertThat(record.getStatus()).isEqualTo(DeployStatus.WARNING);
        assertThat(record.getMessage()).contains("deploy-warn-db-1");
    }

    @Test
    void failsAndRecordsFailureWhenComposeUpFails() throws Exception {
        Project project = createProject("Deploy Bad", true);
        long buildId = BuildFixture.insert(jdbc, project.getId(), 4L, "deploy-bad:1");
        ComposeDockerStub stub = ComposeDockerStub.create(home.resolve("bin-bad"), 4, List.of());
        BuildContext ctx = context(project, buildId, home.resolve("deploy/deploy-bad"));

        assertThatThrownBy(() -> stage(stub).run(ctx))
            .isInstanceOf(DeployException.class)
            .hasMessageContaining("exit=4");

        assertThat(only(project.getId()).getStatus()).isEqualTo(DeployStatus.FAILED);
    }

    @Test
    void warnsWhenPsCannotBeRead() throws Exception {
        Project project = createProject("Deploy PsFail", true);
        long buildId = BuildFixture.insert(jdbc, project.getId(), 5L, "deploy-psfail:1");
        ComposeDockerStub upOkButPsFails = ComposeDockerStub.create(home.resolve("bin-ps"), 0, List.of());
        BuildContext ctx = context(project, buildId, home.resolve("deploy/deploy-psfail"));

        // stub 对 up 与 ps 返回同一个退出码，这里用 0；再用一个只会失败的 ComposeService 验证告警分支
        DeployStage stage = new DeployStage(new ComposeService(
            new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, upOkButPsFails.executable())),
            new ObjectMapper()) {
            @Override
            public List<ComposeContainer> ps(Path deployDir, String slug, OutputSink sink) {
                throw new DeployException("docker compose ps 失败 (exit=1): boom");
            }
        }, new DeployRecordService(deployRecordRepository, projectService), Duration.ZERO);

        StageResult result = stage.run(ctx);

        assertThat(result.status()).isEqualTo(StageStatus.WARNING);
        assertThat(result.message()).contains("无法读取容器状态");
        assertThat(only(project.getId()).getStatus()).isEqualTo(DeployStatus.WARNING);
    }

    @Test
    void warnsWhenPsReturnsNoContainer() throws Exception {
        Project project = createProject("Deploy Empty", true);
        long buildId = BuildFixture.insert(jdbc, project.getId(), 6L, "deploy-empty:1");
        ComposeDockerStub stub = ComposeDockerStub.ok(home.resolve("bin-empty"));
        BuildContext ctx = context(project, buildId, home.resolve("deploy/deploy-empty"));

        StageResult result = stage(stub).run(ctx);

        assertThat(result.status()).isEqualTo(StageStatus.WARNING);
        assertThat(result.message()).contains("未返回任何容器");
    }
}
