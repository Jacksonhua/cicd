package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.build.dto.BuildResponse;
import com.local.cicd.common.ApiException;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

class BuildServiceIT extends AbstractIntegrationTest {

    @Autowired
    BuildService buildService;

    @Autowired
    ProjectService projectService;

    private long project(String name) {
        return projectService.create(new ProjectRequest(name,
            "https://example.com/" + name + ".git", null, "main", null, null, null,
            false, null, null, null, null, null, null, null, null, false, null)).getId();
    }

    @Test
    void createsSequentialBuildNumbersWithSevenPendingStages() {
        long id = project("svc-a");

        Build first = buildService.create(id, BuildRequest.empty());
        Build second = buildService.create(id, BuildRequest.empty());

        assertThat(first.getBuildNo()).isEqualTo(1);
        assertThat(second.getBuildNo()).isEqualTo(2);
        assertThat(first.getStatus()).isEqualTo(BuildStatus.QUEUED);
        assertThat(first.getTriggerType()).isEqualTo(TriggerType.MANUAL);
        assertThat(buildService.stagesOf(first.getId()))
            .extracting(BuildStage::getStage)
            .containsExactly(StageType.CLONE, StageType.BUILD, StageType.IMAGE,
                StageType.PUSH, StageType.TAG, StageType.PREPARE, StageType.DEPLOY);
        assertThat(buildService.stagesOf(first.getId()))
            .extracting(BuildStage::getStatus)
            .containsOnly(StageStatus.PENDING);
    }

    @Test
    void keepsRequestedBranchAndCommit() {
        long id = project("svc-branch");

        Build build = buildService.create(id,
            new BuildRequest("release/1.2", "abc1234", null));

        assertThat(build.getBranch()).isEqualTo("release/1.2");
        assertThat(build.getCommitSha()).isEqualTo("abc1234");
    }

    @Test
    void rejectsSecondBuildWhileOneIsRunning() {
        long id = project("svc-running");
        Build running = buildService.create(id, BuildRequest.empty());
        buildService.startRunning(running.getId());

        assertThatThrownBy(() -> buildService.create(id, BuildRequest.empty()))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("已有构建在运行");
    }

    @Test
    void cancelsQueuedBuildAndSkipsAllStages() {
        long id = project("svc-cancel");
        Build build = buildService.create(id, BuildRequest.empty());

        buildService.cancel(build.getId());

        assertThat(buildService.get(build.getId()).getStatus()).isEqualTo(BuildStatus.CANCELLED);
        assertThat(buildService.stagesOf(build.getId()))
            .extracting(BuildStage::getStatus).containsOnly(StageStatus.SKIPPED);
    }

    @Test
    void refusesToCancelFinishedBuild() {
        long id = project("svc-cancel-done");
        Build build = buildService.create(id, BuildRequest.empty());
        buildService.startRunning(build.getId());
        buildService.completeBuild(build.getId(), BuildStatus.SUCCESS, null, null);

        assertThatThrownBy(() -> buildService.cancel(build.getId()))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("构建已结束");
    }

    @Test
    void pagesBuildsByProjectAndStatus() {
        long a = project("svc-page-a");
        long b = project("svc-page-b");
        Build a1 = buildService.create(a, BuildRequest.empty());
        buildService.create(a, BuildRequest.empty());
        buildService.create(b, BuildRequest.empty());
        buildService.startRunning(a1.getId());
        buildService.completeBuild(a1.getId(), BuildStatus.SUCCESS, null, null);

        var page = buildService.pageResponses(a, BuildStatus.SUCCESS,
            PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "id")));

        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent()).extracting(BuildResponse::buildNo).containsExactly(1);
        assertThat(page.getContent().get(0).projectSlug()).isEqualTo("svc-page-a");
    }

    @Test
    void recoveryInterruptsRunningAndRequeuesQueued() {
        long runningProject = project("svc-rec-a");
        long queuedProject = project("svc-rec-b");
        Build running = buildService.create(runningProject, BuildRequest.empty());
        buildService.startRunning(running.getId());
        buildService.startStage(running.getId(), StageType.CLONE);
        Build queued = buildService.create(queuedProject, BuildRequest.empty());

        BuildService.RecoveryResult result = buildService.recover();

        assertThat(result.interrupted()).isEqualTo(1);
        assertThat(result.queued()).containsExactly(queued.getId());
        Build recovered = buildService.get(running.getId());
        assertThat(recovered.getStatus()).isEqualTo(BuildStatus.INTERRUPTED);
        assertThat(recovered.getErrorStage()).isEqualTo(StageType.CLONE);
        assertThat(recovered.getErrorMessage()).contains("应用重启");
        assertThat(buildService.stagesOf(running.getId()))
            .filteredOn(stage -> stage.getStage() == StageType.CLONE)
            .extracting(BuildStage::getStatus).containsExactly(StageStatus.FAILED);
    }

    @Test
    void applyArtifactsOnlyWritesProvidedValues() {
        long id = project("svc-artifacts");
        Build build = buildService.create(id, BuildRequest.empty());

        buildService.applyArtifacts(build.getId(), "1.2.0", "abcdef", "init",
            null, null, "target/app.jar");

        Build loaded = buildService.get(build.getId());
        assertThat(loaded.getPomVersion()).isEqualTo("1.2.0");
        assertThat(loaded.getCommitSha()).isEqualTo("abcdef");
        assertThat(loaded.getCommitMessage()).isEqualTo("init");
        assertThat(loaded.getArtifactPath()).isEqualTo("target/app.jar");
        assertThat(loaded.getTagName()).isNull();
    }
}
