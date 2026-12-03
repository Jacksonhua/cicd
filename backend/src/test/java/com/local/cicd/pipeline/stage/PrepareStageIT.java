package com.local.cicd.pipeline.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.local.cicd.build.EffectiveSettings;
import com.local.cicd.build.EffectiveSettingsFactory;
import com.local.cicd.build.StageStatus;
import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigFormat;
import com.local.cicd.config.ConfigOutputService;
import com.local.cicd.config.RendererRegistry;
import com.local.cicd.config.dto.ConfigOutputRequest;
import com.local.cicd.deploy.ComposeResolver;
import com.local.cicd.deploy.ComposeService;
import com.local.cicd.deploy.DeployConfigWriter;
import com.local.cicd.deploy.DeployDirectoryWriter;
import com.local.cicd.deploy.DeployException;
import com.local.cicd.deploy.DeployPaths;
import com.local.cicd.deploy.DeployRecord;
import com.local.cicd.deploy.DeployRecordRepository;
import com.local.cicd.deploy.DeployRecordService;
import com.local.cicd.deploy.DeployStatus;
import com.local.cicd.deploy.EnvFileWriter;
import com.local.cicd.exec.CommandResolver;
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
import com.local.cicd.variable.VariableService;
import com.local.cicd.variable.dto.VariableRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class PrepareStageIT extends AbstractIntegrationTest {

    @Autowired
    ProjectService projectService;

    @Autowired
    VariableService variableService;

    @Autowired
    ConfigOutputService configOutputService;

    @Autowired
    DeployRecordRepository deployRecordRepository;

    @Autowired
    JdbcTemplate jdbc;

    @TempDir
    Path home;

    private PrepareStage stage(ComposeDockerStub stub) {
        RendererRegistry renderers = new RendererRegistry();
        return new PrepareStage(
            variableService,
            new ComposeResolver(),
            new DeployDirectoryWriter(
                new DeployPaths(TestProperties.at(home)),
                configOutputService,
                new DeployConfigWriter(renderers),
                new EnvFileWriter(renderers)),
            new ComposeService(
                new ProcessCommandRunner(),
                new CommandResolver(new ToolProperties(null, null, stub.executable())),
                new ObjectMapper()),
            new DeployRecordService(deployRecordRepository, projectService));
    }

    private Project createProject(String name, ComposeMode mode, String composeContent) {
        return projectService.create(new ProjectRequest(
            name, "https://example.com/demo.git", null, "main", null, null, null,
            false, null, null, null, null, null,
            mode, composeContent, null, true, null));
    }

    private BuildContext context(Project project, long buildId, Path workspace, Path logDir) {
        ResolvedProjectSettings settings = new ProjectSettingsResolver().resolve(project, null);
        EffectiveSettings effective = new EffectiveSettingsFactory(TestProperties.at(home))
            .create(settings);
        BuildContext ctx = new BuildContext(buildId, 1L, project, settings, effective, "main",
            "0".repeat(40), new RecordingBuildLog(logDir));
        ctx.setWorkspace(workspace);
        ctx.setImageRef(settings.imageRepo() + ":v1.0.0-000101-01");
        return ctx;
    }

    private void seedVariablesAndOutput(Project project) {
        long projectId = project.getId();
        variableService.upsert(projectId,
            new VariableRequest("spring.datasource.password", "db-pass", true, null));
        variableService.upsert(projectId, new VariableRequest("app.port", "8080", false, null));
        // OVERRIDE compose 用 {{image.repo}}，约定值取自项目的镜像地址
        variableService.upsert(projectId,
            new VariableRequest("image.repo", project.getSlug(), false, null));
        configOutputService.create(projectId, new ConfigOutputRequest("prod-yml",
            ConfigFormat.YML, ConfigAnchor.DEPLOY, "config/application-prod.yml", null, true, 0));
    }

    @Test
    void preparesDeployDirectoryAndWritesMaskedSnapshot() throws Exception {
        Project project = createProject("Deploy Demo", ComposeMode.REPO, null);
        seedVariablesAndOutput(project);

        Path workspace = Files.createDirectories(home.resolve("ws"));
        Files.writeString(workspace.resolve("docker-compose.yml"),
            "services:\n  web:\n    image: demo:1\n    env_file:\n      - .env\n");

        long buildId = BuildFixture.insert(jdbc, project.getId(), 1L, "demo:v1.0.0-000101-01");
        ComposeDockerStub stub = ComposeDockerStub.ok(home.resolve("bin"));
        BuildContext ctx = context(project, buildId, workspace, home);

        StageResult result = stage(stub).run(ctx);

        assertThat(result.status()).isEqualTo(StageStatus.SUCCESS);

        Path deployDir = home.resolve("deploy").resolve(project.getSlug());
        assertThat(ctx.getDeployDir()).isEqualTo(deployDir);
        assertThat(Files.readString(deployDir.resolve("docker-compose.yml")))
            .contains("image: demo:1");
        assertThat(Files.readString(deployDir.resolve("config/application-prod.yml")))
            .contains("password: db-pass");
        assertThat(Files.readString(deployDir.resolve(".env")))
            .contains("SPRING_PROFILES_ACTIVE=prod")
            .contains("SPRING_DATASOURCE_PASSWORD=db-pass")
            .contains("APP_PORT=8080");

        assertThat(stub.args()).containsExactly(
            "compose -p " + project.getSlug() + " config -q");

        List<DeployRecord> records = deployRecordRepository.findByProjectIdOrderByIdDesc(project.getId());
        assertThat(records).hasSize(1);
        DeployRecord record = records.get(0);
        assertThat(record.getBuildId()).isEqualTo(buildId);
        assertThat(record.getStatus()).isEqualTo(DeployStatus.PREPARED);
        assertThat(record.getImageRef()).isEqualTo(ctx.getImageRef());
        assertThat(record.getConfigSnapshot())
            .contains("SPRING_DATASOURCE_PASSWORD=\"********\"")
            .contains("### config/application-prod.yml")
            .doesNotContain("db-pass");
        assertThat(record.getComposeSnapshot()).contains("image: demo:1");
        assertThat(record.getComposeSnapshot()).doesNotContain("db-pass");
    }

    @Test
    void overrideComposeIsRenderedAndCopiedIntoDeployDirectory() throws Exception {
        Project project = createProject("Override Demo", ComposeMode.OVERRIDE,
            "services:\n  web:\n    image: {{image.repo}}:${TAG}\n");
        seedVariablesAndOutput(project);

        Path workspace = Files.createDirectories(home.resolve("ws2"));
        Files.writeString(workspace.resolve("docker-compose.yml"), "services:\n  stale: {}\n");

        long buildId = BuildFixture.insert(jdbc, project.getId(), 2L, "override-demo:1");
        ComposeDockerStub stub = ComposeDockerStub.ok(home.resolve("bin-2"));
        BuildContext ctx = context(project, buildId, workspace, home);

        stage(stub).run(ctx);

        String compose = Files.readString(
            home.resolve("deploy").resolve(project.getSlug()).resolve("docker-compose.yml"));
        assertThat(compose).contains("image: override-demo:${TAG}");
        assertThat(compose).doesNotContain("{{");
    }

    @Test
    void failsWhenComposeValidationFailsAndWritesNoRecord() throws Exception {
        Project project = createProject("Bad Compose", ComposeMode.OVERRIDE,
            "services:\n  web:\n    image: demo:1\n");
        Path workspace = Files.createDirectories(home.resolve("ws3"));
        long buildId = BuildFixture.insert(jdbc, project.getId(), 3L, "bad-compose:1");

        ComposeDockerStub stub = ComposeDockerStub.create(home.resolve("bin-3"), 3, List.of());
        BuildContext ctx = context(project, buildId, workspace, home);

        assertThatThrownBy(() -> stage(stub).run(ctx))
            .isInstanceOf(DeployException.class)
            .hasMessageContaining("config")
            .hasMessageContaining("exit=3");

        assertThat(stub.args()).hasSize(1);
        assertThat(deployRecordRepository.findByProjectIdOrderByIdDesc(project.getId())).isEmpty();
    }

    @Test
    void failsBeforeCallingDockerWhenRepoHasNoComposeFile() throws Exception {
        Project project = createProject("No Compose", ComposeMode.REPO, null);
        Path workspace = Files.createDirectories(home.resolve("ws4"));
        long buildId = BuildFixture.insert(jdbc, project.getId(), 4L, "no-compose:1");

        ComposeDockerStub stub = ComposeDockerStub.ok(home.resolve("bin-4"));
        BuildContext ctx = context(project, buildId, workspace, home);

        assertThatThrownBy(() -> stage(stub).run(ctx))
            .isInstanceOf(DeployException.class)
            .hasMessageContaining("compose.yml");

        assertThat(stub.calls()).isEmpty();
    }
}
