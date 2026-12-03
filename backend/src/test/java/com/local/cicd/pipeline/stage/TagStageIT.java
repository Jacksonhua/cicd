package com.local.cicd.pipeline.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.local.cicd.build.EffectiveSettings;
import com.local.cicd.build.EffectiveSettingsFactory;
import com.local.cicd.build.GitAuthProvider;
import com.local.cicd.build.StageStatus;
import com.local.cicd.common.CicdProperties;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.git.GitService;
import com.local.cicd.git.PushStatus;
import com.local.cicd.git.TagOutcome;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.StageException;
import com.local.cicd.pipeline.StageResult;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.support.RecordingBuildLog;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TagStageIT {

    private static final String KEY = "Y2ljZC10ZXN0LWtleS0wMTIzNDU2Nzg5YWJjZGVmZ2g=";

    @TempDir
    Path home;

    private final GitService git = mock(GitService.class);
    private final GitAuthProvider auth = mock(GitAuthProvider.class);
    private final TagStage stage = new TagStage(git, auth);

    private BuildContext context(String tag, boolean pushEnabled) {
        Project project = new Project();
        project.setId(1L);
        project.setSlug("demo");
        project.setRepoUrl("https://example.com/demo.git");
        project.setTagPushEnabled(pushEnabled);
        ResolvedProjectSettings settings = new ProjectSettingsResolver().resolve(project, null);
        EffectiveSettings effective = new EffectiveSettingsFactory(new CicdProperties(
            home.toString(), KEY, "Asia/Shanghai", 2, 30, 5,
            "", new ToolProperties(null, null, null))).create(settings);
        BuildContext ctx = new BuildContext(1L, 1L, project, settings, effective,
            "main", "0".repeat(40), new RecordingBuildLog(home));
        ctx.setWorkspace(home);
        ctx.setTag(tag);
        return ctx;
    }

    @Test
    void createsLocalTagAndSkipsPushWhenDisabled() {
        BuildContext ctx = context("v1.0.0-261202-01", false);

        StageResult result = stage.run(ctx);

        verify(git).createAnnotatedTag(eq(home), eq("v1.0.0-261202-01"), any());
        assertThat(result.status()).isEqualTo(StageStatus.SKIPPED);
    }

    @Test
    void warnsWhenPushFails() {
        when(git.pushTagWithDetails(any(), any(), any()))
            .thenReturn(new TagOutcome("v1.0.0-261202-01", PushStatus.FAILED, "rejected"));
        BuildContext ctx = context("v1.0.0-261202-01", true);

        assertThat(stage.run(ctx).status()).isEqualTo(StageStatus.WARNING);
    }

    @Test
    void failsWhenTagWasNotAllocated() {
        assertThatThrownBy(() -> stage.run(context(null, true)))
            .isInstanceOf(StageException.class);
    }
}
