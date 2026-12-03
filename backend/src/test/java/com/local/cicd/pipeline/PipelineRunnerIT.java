package com.local.cicd.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.build.Build;
import com.local.cicd.build.BuildCancelRegistry;
import com.local.cicd.build.BuildContextFactory;
import com.local.cicd.build.BuildService;
import com.local.cicd.build.BuildStage;
import com.local.cicd.build.BuildStatus;
import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PipelineRunnerIT extends AbstractIntegrationTest {

    @Autowired
    BuildService buildService;

    @Autowired
    BuildContextFactory contextFactory;

    @Autowired
    BuildCancelRegistry cancellations;

    @Autowired
    ProjectService projectService;

    private long project(String name) {
        return projectService.create(new ProjectRequest(name,
            "https://example.com/" + name + ".git", null, "main", null, null, null,
            false, null, null, null, null, null, null, null, null, false, null)).getId();
    }

    private Build queued(String slug) {
        return buildService.create(project(slug), BuildRequest.empty());
    }

    private PipelineRunner runner(List<Stage> stages) {
        return new PipelineRunner(buildService, contextFactory, new StageRegistry(stages), cancellations, true);
    }

    private List<Stage> allStages(StageAction action) {
        return Arrays.stream(StageType.values())
            .<Stage>map(type -> new FakeStage(type, action))
            .toList();
    }

    private StageStatus statusOf(long buildId, StageType type) {
        return buildService.stagesOf(buildId).stream()
            .filter(stage -> stage.getStage() == type)
            .map(BuildStage::getStatus)
            .findFirst().orElseThrow();
    }

    @Test
    void runsAllStagesAndCompletesSuccessfully() {
        Build build = queued("pipe-ok");

        runner(allStages(ctx -> StageResult.ok())).run(build.getId());

        Build finished = buildService.get(build.getId());
        assertThat(finished.getStatus()).isEqualTo(BuildStatus.SUCCESS);
        assertThat(finished.getStartedAt()).isNotNull();
        assertThat(finished.getFinishedAt()).isNotNull();
        assertThat(finished.getDurationMs()).isNotNull();
        assertThat(buildService.stagesOf(build.getId()))
            .extracting(BuildStage::getStatus).containsOnly(StageStatus.SUCCESS);
        assertThat(Path.of(finished.getLogPath())).exists();
        assertThat(readLog(finished)).contains("[CLONE]");
    }

    @Test
    void stopsAtFailingStageAndSkipsTheRest() {
        Build build = queued("pipe-fail");
        List<Stage> stages = List.of(
            new FakeStage(StageType.CLONE, ctx -> StageResult.ok()),
            new FakeStage(StageType.BUILD, ctx -> {
                throw new StageException("mvn 退出码 1");
            }));

        runner(stages).run(build.getId());

        Build finished = buildService.get(build.getId());
        assertThat(finished.getStatus()).isEqualTo(BuildStatus.FAILED);
        assertThat(finished.getErrorStage()).isEqualTo(StageType.BUILD);
        assertThat(finished.getErrorMessage()).contains("mvn 退出码 1");
        assertThat(statusOf(build.getId(), StageType.CLONE)).isEqualTo(StageStatus.SUCCESS);
        assertThat(statusOf(build.getId(), StageType.BUILD)).isEqualTo(StageStatus.FAILED);
        assertThat(statusOf(build.getId(), StageType.TAG)).isEqualTo(StageStatus.SKIPPED);
        assertThat(statusOf(build.getId(), StageType.DEPLOY)).isEqualTo(StageStatus.SKIPPED);
    }

    @Test
    void warningDoesNotStopPipeline() {
        Build build = queued("pipe-warn");
        List<Stage> stages = List.of(
            new FakeStage(StageType.TAG, ctx -> StageResult.warning("tag 推送失败")));

        runner(stages).run(build.getId());

        assertThat(buildService.get(build.getId()).getStatus()).isEqualTo(BuildStatus.SUCCESS);
        assertThat(statusOf(build.getId(), StageType.TAG)).isEqualTo(StageStatus.WARNING);
        assertThat(statusOf(build.getId(), StageType.PUSH)).isEqualTo(StageStatus.SKIPPED);
    }

    @Test
    void cancelDuringStageMarksBuildCancelled() {
        Build build = queued("pipe-cancel");
        List<Stage> stages = List.of(
            new FakeStage(StageType.CLONE, ctx -> StageResult.ok()),
            new FakeStage(StageType.BUILD, ctx -> {
                cancellations.requestCancel(ctx.getBuildId());
                throw new StageException("命令被终止");
            }));

        runner(stages).run(build.getId());

        assertThat(buildService.get(build.getId()).getStatus()).isEqualTo(BuildStatus.CANCELLED);
        assertThat(statusOf(build.getId(), StageType.BUILD)).isEqualTo(StageStatus.CANCELLED);
        assertThat(statusOf(build.getId(), StageType.TAG)).isEqualTo(StageStatus.SKIPPED);
    }

    @Test
    void recordsExitCodeFromAttributes() {
        Build build = queued("pipe-exit");
        List<Stage> stages = List.of(new FakeStage(StageType.BUILD, ctx -> {
            ctx.getAttributes().put("exitCode", "137");
            throw new StageException("mvn 退出码 137");
        }));

        runner(stages).run(build.getId());

        BuildStage failed = buildService.stagesOf(build.getId()).stream()
            .filter(stage -> stage.getStage() == StageType.BUILD).findFirst().orElseThrow();
        assertThat(failed.getExitCode()).isEqualTo(137);
    }

    @Test
    void skipsUnimplementedStagesWithoutFailing() {
        Build build = queued("pipe-partial");
        List<Stage> stages = List.of(new FakeStage(StageType.CLONE, ctx -> StageResult.ok()));

        runner(stages).run(build.getId());

        assertThat(buildService.get(build.getId()).getStatus()).isEqualTo(BuildStatus.SUCCESS);
        assertThat(statusOf(build.getId(), StageType.CLONE)).isEqualTo(StageStatus.SUCCESS);
        assertThat(statusOf(build.getId(), StageType.IMAGE)).isEqualTo(StageStatus.SKIPPED);
        assertThat(statusOf(build.getId(), StageType.DEPLOY)).isEqualTo(StageStatus.SKIPPED);
    }

    private String readLog(Build build) {
        try {
            return Files.readString(Path.of(build.getLogPath()));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @FunctionalInterface
    interface StageAction {
        StageResult run(BuildContext ctx) throws Exception;
    }

    static final class FakeStage implements Stage {

        private final StageType type;
        private final StageAction action;

        FakeStage(StageType type, StageAction action) {
            this.type = type;
            this.action = action;
        }

        @Override
        public StageType type() {
            return type;
        }

        @Override
        public StageResult run(BuildContext ctx) throws Exception {
            return action.run(ctx);
        }
    }
}
