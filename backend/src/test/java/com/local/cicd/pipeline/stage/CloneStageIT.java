package com.local.cicd.pipeline.stage;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.build.EffectiveSettings;
import com.local.cicd.build.EffectiveSettingsFactory;
import com.local.cicd.build.StageStatus;
import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigFormat;
import com.local.cicd.config.ConfigOutputService;
import com.local.cicd.config.dto.ConfigOutputRequest;
import com.local.cicd.git.GitService;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.StageResult;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.support.GitFixture;
import com.local.cicd.support.RecordingBuildLog;
import com.local.cicd.variable.VariableService;
import com.local.cicd.variable.dto.VariableRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CloneStageIT extends AbstractIntegrationTest {

    @Autowired
    CloneStage stage;

    @Autowired
    ProjectService projectService;

    @Autowired
    ProjectSettingsResolver settingsResolver;

    @Autowired
    EffectiveSettingsFactory effectiveFactory;

    @Autowired
    ConfigOutputService configOutputService;

    @Autowired
    VariableService variableService;

    @Autowired
    GitService gitService;

    @Test
    void clonesAndRendersBuildAnchorOutputs() throws Exception {
        try (GitFixture fixture = GitFixture.create("2.3.1")) {
            Project project = projectService.create(new ProjectRequest("Clone Demo",
                fixture.remote.toString(), null, "main", null, null, null,
                false, null, null, null, null, null, null, null, null, false, null));
            variableService.upsert(project.getId(),
                new VariableRequest("spring.datasource.url", "jdbc:mysql://db/x", false, null));
            configOutputService.create(project.getId(), new ConfigOutputRequest(
                "prod-yml", ConfigFormat.YML, ConfigAnchor.BUILD,
                "src/main/resources/application-prod.yml", null, true, 0));

            Project loaded = projectService.get(project.getId());
            ResolvedProjectSettings settings = settingsResolver.resolve(loaded, null);
            EffectiveSettings effective = effectiveFactory.create(settings);
            BuildContext ctx = new BuildContext(1L, 1L, loaded, settings, effective,
                "main", null, new RecordingBuildLog());

            StageResult result = stage.run(ctx);

            assertThat(result.status()).isEqualTo(StageStatus.SUCCESS);
            assertThat(ctx.getPomVersion()).isEqualTo("2.3.1");
            assertThat(ctx.getCommitSha()).isEqualTo(fixture.headSha());
            assertThat(ctx.getCommitSubject()).isEqualTo("init fixture");
            assertThat(ctx.getWorkspace().resolve("pom.xml")).exists();

            Path rendered = ctx.getWorkspace().resolve("src/main/resources/application-prod.yml");
            assertThat(rendered).exists();
            assertThat(Files.readString(rendered))
                .contains("spring:").contains("jdbc:mysql://db/x");
        }
    }

    /** 契约 §9 的回归：只有 master 的仓库 + 项目未配 defaultBranch 时，必须回落到 master。 */
    @Test
    void fallsBackToMasterWhenProjectHasNoDefaultBranch() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.4.0", "master")) {
            Project project = projectService.create(new ProjectRequest("Clone Master",
                fixture.remote.toString(), null, null, null, null, null,
                false, null, null, null, null, null, null, null, null, false, null));
            Project loaded = projectService.get(project.getId());
            ResolvedProjectSettings settings = settingsResolver.resolve(loaded, null);
            BuildContext ctx = new BuildContext(4L, 1L, loaded, settings,
                effectiveFactory.create(settings), null, null, new RecordingBuildLog());

            StageResult result = stage.run(ctx);

            assertThat(result.status()).isEqualTo(StageStatus.SUCCESS);
            assertThat(ctx.getCommitSha()).isEqualTo(fixture.headSha());
            assertThat(ctx.getWorkspace().resolve("pom.xml")).exists();
        }
    }

    @Test
    void failsFastWhenRepoIsUnreachable() throws Exception {
        Project project = projectService.create(new ProjectRequest("Clone Broken",
            "file:///definitely-not-a-repo.git", null, "main", null, null, null,
            false, null, null, null, null, null, null, null, null, false, null));
        ResolvedProjectSettings settings = settingsResolver.resolve(project, null);
        BuildContext ctx = new BuildContext(2L, 1L, project, settings, effectiveFactory.create(settings),
            "main", null, new RecordingBuildLog());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> stage.run(ctx))
            .isInstanceOf(com.local.cicd.git.GitException.class);
    }

    @Test
    void usesRealRemoteAfterClone() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            Project project = projectService.create(new ProjectRequest("Clone Remote",
                fixture.remote.toString(), null, "main", null, null, null,
                false, null, null, null, null, null, null, null, null, false, null));
            ResolvedProjectSettings settings = settingsResolver.resolve(project, null);
            BuildContext ctx = new BuildContext(3L, 4L, project, settings, effectiveFactory.create(settings),
                "main", null, new RecordingBuildLog());

            stage.run(ctx);

            assertThat(gitService.identity(ctx.getWorkspace())).isNotNull();
            String remote = new String(new ProcessBuilder("git", "-C",
                ctx.getWorkspace().toString(), "remote", "get-url", "origin")
                .start().getInputStream().readAllBytes());
            assertThat(remote.trim()).isEqualTo(fixture.remote.toString());
        }
    }
}
