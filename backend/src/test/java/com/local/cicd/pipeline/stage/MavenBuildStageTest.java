package com.local.cicd.pipeline.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.build.EffectiveSettings;
import com.local.cicd.build.StageType;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandRunner;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.exec.OutputSink;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.StageException;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.support.RecordingBuildLog;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

class MavenBuildStageTest {

    @TempDir
    Path workspace;

    private final RecordingCommandRunner runner = new RecordingCommandRunner();
    private final TagAllocator tagAllocator = Mockito.mock(TagAllocator.class);
    private final MavenBuildStage stage = new MavenBuildStage(runner,
        new CommandResolver(new ToolProperties(null, null, null)), new JarResolver(), tagAllocator);

    private BuildContext context(String customCommand, String modulePath) throws Exception {
        Project project = new Project();
        project.setId(1L);
        project.setName("Demo");
        project.setSlug("demo");
        project.setRepoUrl("https://example.com/demo.git");
        project.setBuildCommand(customCommand);
        project.setModulePath(modulePath);

        ResolvedProjectSettings settings = new ProjectSettingsResolver().resolve(project, null);
        EffectiveSettings effective = new EffectiveSettings(settings.slug(), settings.branch(),
            settings.buildCommand(), settings.jarGlob(), settings.modulePath(),
            settings.dockerfilePath(), settings.composeFileName(), settings.imageRepo(),
            settings.tagPushEnabled(), settings.deployEnabled(), settings.envName(),
            ZoneId.of("Asia/Shanghai"), workspace.getParent(), 2, 30, 5);

        BuildContext ctx = new BuildContext(9L, 3L, project, settings, effective,
            "main", null, new RecordingBuildLog(workspace.resolve("3.log")));
        ctx.setWorkspace(workspace);
        return ctx;
    }

    @Test
    void defaultCommandUsesConfiguredMavenAndModuleFlags() throws Exception {
        BuildContext ctx = context(null, "service-a");
        Files.createDirectories(workspace.resolve("service-a/target"));
        Files.writeString(workspace.resolve("service-a/target/app.jar"), "x");
        runner.result = success();

        stage.run(ctx);

        assertThat(runner.lastRunKey).isEqualTo("build-9");
        assertThat(runner.last.argv().get(0))
            .isEqualTo(new CommandResolver(new ToolProperties(null, null, null)).mvn());
        assertThat(runner.last.argv()).contains("-pl", "service-a", "-am", "clean", "package");
        assertThat(runner.last.timeout()).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void moduleProjectWithoutRootPomBuildsInsideModuleDirectory() throws Exception {
        BuildContext ctx = context(null, "backend");
        Files.createDirectories(workspace.resolve("backend/target"));
        Files.writeString(workspace.resolve("backend/pom.xml"), "<project/>");
        Files.writeString(workspace.resolve("backend/target/app.jar"), "x");
        runner.result = success();

        stage.run(ctx);

        // 根没有 pom.xml，-pl 会报 "Could not find the selected project in the reactor"
        assertThat(runner.last.argv()).doesNotContain("-pl", "-am");
        assertThat(runner.last.argv()).contains("clean", "package");
        assertThat(runner.last.workDir())
            .isEqualTo(workspace.toAbsolutePath().normalize().resolve("backend"));
        assertThat(ctx.getJarPath()).isEqualTo("backend/target/app.jar");
    }

    @Test
    void reactorWithRootPomKeepsModuleSelection() throws Exception {
        BuildContext ctx = context(null, "backend");
        Files.writeString(workspace.resolve("pom.xml"), "<project/>");
        Files.createDirectories(workspace.resolve("backend/target"));
        Files.writeString(workspace.resolve("backend/pom.xml"), "<project/>");
        Files.writeString(workspace.resolve("backend/target/app.jar"), "x");
        runner.result = success();

        stage.run(ctx);

        assertThat(runner.last.argv()).contains("-pl", "backend", "-am");
        assertThat(runner.last.workDir()).isEqualTo(workspace);
    }

    @Test
    void customCommandGoesThroughShell() throws Exception {
        BuildContext ctx = context("mvn -B verify -Pprod", null);
        Files.createDirectories(workspace.resolve("target"));
        Files.writeString(workspace.resolve("target/app.jar"), "x");
        runner.result = success();

        stage.run(ctx);

        String first = runner.last.argv().get(0);
        assertThat(first).isIn("cmd.exe", "sh");
        assertThat(runner.last.argv().get(runner.last.argv().size() - 1))
            .isEqualTo("mvn -B verify -Pprod");
    }

    @Test
    void resolvesArtifactIntoContext() throws Exception {
        BuildContext ctx = context(null, null);
        Files.createDirectories(workspace.resolve("target"));
        Files.writeString(workspace.resolve("target/app-1.0.0.jar"), "x");
        runner.result = success();

        stage.run(ctx);

        assertThat(ctx.getJarPath()).isEqualTo("target/app-1.0.0.jar");
    }

    @Test
    void recordsExitCodeAndFailsOnNonZero() throws Exception {
        BuildContext ctx = context(null, null);
        runner.result = new CommandResult(2, false, Duration.ofSeconds(1), "boom");

        assertThatThrownBy(() -> stage.run(ctx))
            .isInstanceOf(StageException.class)
            .hasMessageContaining("退出码 2");
        assertThat(ctx.getAttributes().get("exitCode")).isEqualTo("2");
    }

    @Test
    void reportsTimeout() throws Exception {
        BuildContext ctx = context(null, null);
        runner.result = new CommandResult(1, true, Duration.ofMinutes(30), "");

        assertThatThrownBy(() -> stage.run(ctx))
            .isInstanceOf(StageException.class)
            .hasMessageContaining("TIMEOUT after 30m");
    }

    @Test
    void typeIsBuild() {
        assertThat(stage.type()).isEqualTo(StageType.BUILD);
    }

    private CommandResult success() {
        return new CommandResult(0, false, Duration.ofSeconds(1), "");
    }

    static final class RecordingCommandRunner implements CommandRunner {

        CommandSpec last;
        String lastRunKey;
        CommandResult result = new CommandResult(0, false, Duration.ZERO, "");

        @Override
        public CommandResult run(CommandSpec spec, OutputSink sink) {
            return run(null, spec, sink);
        }

        @Override
        public CommandResult run(String runKey, CommandSpec spec, OutputSink sink) {
            this.lastRunKey = runKey;
            this.last = spec;
            return result;
        }

        @Override
        public void cancel(String runKey) {
            // 单测不涉及真实进程
        }
    }
}
