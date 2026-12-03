package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import com.local.cicd.support.AbstractIntegrationTest;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

class BuildRepositoryIT extends AbstractIntegrationTest {

    @Autowired
    BuildRepository builds;

    @Autowired
    BuildStageRepository stages;

    @Autowired
    ProjectRepository projects;

    private long project(String slug) {
        Project p = new Project();
        p.setName(slug);
        p.setSlug(slug);
        p.setRepoUrl("https://example.com/" + slug + ".git");
        return projects.save(p).getId();
    }

    private Build build(long projectId, int buildNo, BuildStatus status, String tagName) {
        Build b = new Build();
        b.setProjectId(projectId);
        b.setBuildNo(buildNo);
        b.setStatus(status);
        b.setTriggerType(TriggerType.MANUAL);
        b.setTagName(tagName);
        return builds.saveAndFlush(b);
    }

    @Test
    void reportsMaxBuildNoPerProject() {
        long a = project("repo-a");
        long b = project("repo-b");

        assertThat(builds.maxBuildNo(a)).isZero();
        build(a, 1, BuildStatus.SUCCESS, null);
        build(a, 2, BuildStatus.FAILED, null);
        build(b, 1, BuildStatus.SUCCESS, null);

        assertThat(builds.maxBuildNo(a)).isEqualTo(2);
        assertThat(builds.maxBuildNo(b)).isEqualTo(1);
    }

    @Test
    void findsLatestBuildOfProject() {
        long a = project("repo-latest");
        build(a, 1, BuildStatus.SUCCESS, null);
        build(a, 3, BuildStatus.QUEUED, null);

        assertThat(builds.findFirstByProjectIdOrderByBuildNoDesc(a))
            .get().extracting(Build::getBuildNo).isEqualTo(3);
    }

    @Test
    void pagesByProjectAndStatus() {
        long a = project("repo-page");
        build(a, 1, BuildStatus.SUCCESS, null);
        build(a, 2, BuildStatus.FAILED, null);
        build(a, 3, BuildStatus.SUCCESS, null);

        Page<Build> success = builds.findByProjectIdAndStatus(a, BuildStatus.SUCCESS,
            PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "id")));

        assertThat(success.getTotalElements()).isEqualTo(2);
        assertThat(success.getContent()).extracting(Build::getBuildNo).containsExactly(3);
        assertThat(builds.existsByProjectIdAndStatus(a, BuildStatus.RUNNING)).isFalse();
        assertThat(builds.existsByProjectIdAndStatus(a, BuildStatus.FAILED)).isTrue();
    }

    @Test
    void rejectsDuplicateTagNameWithinProject() {
        long a = project("repo-tag");
        build(a, 1, BuildStatus.SUCCESS, "v1.0.0-261201-01");

        assertThatThrownBy(() -> build(a, 2, BuildStatus.QUEUED, "v1.0.0-261201-01"))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void allowsMultipleBuildsWithoutTag() {
        long a = project("repo-null-tag");
        build(a, 1, BuildStatus.QUEUED, null);
        build(a, 2, BuildStatus.QUEUED, null);

        assertThat(builds.findByProjectId(a, PageRequest.of(0, 10)).getTotalElements())
            .isEqualTo(2);
    }

    @Test
    void rejectsDuplicateStageForBuild() {
        long a = project("repo-stage");
        Build b = build(a, 1, BuildStatus.QUEUED, null);
        BuildStage stage = new BuildStage();
        stage.setBuildId(b.getId());
        stage.setStage(StageType.CLONE);
        stage.setStatus(StageStatus.PENDING);
        stages.saveAndFlush(stage);

        BuildStage duplicate = new BuildStage();
        duplicate.setBuildId(b.getId());
        duplicate.setStage(StageType.CLONE);
        duplicate.setStatus(StageStatus.PENDING);

        assertThatThrownBy(() -> stages.saveAndFlush(duplicate))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void storesStageTimestampsAndExitCode() {
        long a = project("repo-stage-fields");
        Build b = build(a, 1, BuildStatus.RUNNING, null);
        LocalDateTime now = LocalDateTime.now();
        BuildStage stage = new BuildStage();
        stage.setBuildId(b.getId());
        stage.setStage(StageType.BUILD);
        stage.setStatus(StageStatus.FAILED);
        stage.setExitCode(1);
        stage.setMessage("mvn 退出码 1");
        stage.setStartedAt(now);
        stage.setFinishedAt(now);
        stages.saveAndFlush(stage);

        BuildStage loaded = stages.findByBuildIdAndStage(b.getId(), StageType.BUILD).orElseThrow();
        assertThat(loaded.getExitCode()).isEqualTo(1);
        assertThat(loaded.getStatus()).isEqualTo(StageStatus.FAILED);
        assertThat(loaded.getMessage()).isEqualTo("mvn 退出码 1");
    }
}
