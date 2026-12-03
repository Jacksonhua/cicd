package com.local.cicd.build;

import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.build.dto.BuildResponse;
import com.local.cicd.build.dto.StageResponse;
import com.local.cicd.common.ApiException;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BuildService {

    private static final int MESSAGE_LIMIT = 4000;

    private final BuildRepository builds;
    private final BuildStageRepository stages;
    private final ProjectRepository projects;
    private final BuildRunOptions runOptions;
    private final BuildCancelRegistry cancellations;

    public BuildService(BuildRepository builds, BuildStageRepository stages,
                        ProjectRepository projects, BuildRunOptions runOptions,
                        BuildCancelRegistry cancellations) {
        this.builds = builds;
        this.stages = stages;
        this.projects = projects;
        this.runOptions = runOptions;
        this.cancellations = cancellations;
    }

    @Transactional
    public Build create(long projectId, BuildRequest request) {
        return create(projectId, request, TriggerType.MANUAL, "manual");
    }

    @Transactional
    public Build create(long projectId, BuildRequest request,
                        TriggerType triggerType, String triggerBy) {
        Project project = projects.findByIdForUpdate(projectId)
            .orElseThrow(() -> ApiException.notFound("PROJECT_NOT_FOUND", "项目不存在: " + projectId));
        if (builds.existsByProjectIdAndStatus(projectId, BuildStatus.RUNNING)) {
            throw ApiException.conflict("BUILD_ALREADY_RUNNING",
                "项目 " + project.getSlug() + " 已有构建在运行");
        }
        Build build = new Build();
        build.setProjectId(projectId);
        build.setBuildNo(builds.maxBuildNo(projectId) + 1);
        build.setStatus(BuildStatus.QUEUED);
        build.setTriggerType(triggerType);
        build.setTriggerBy(triggerBy);
        build.setBranch(resolveBranch(project, request.branch()));
        build.setCommitSha(blankToNull(request.commit()));
        Build saved = builds.save(build);

        for (StageType type : StageType.values()) {
            BuildStage stage = new BuildStage();
            stage.setBuildId(saved.getId());
            stage.setStage(type);
            stage.setStatus(StageStatus.PENDING);
            stages.save(stage);
        }
        runOptions.putTagPush(saved.getId(), request.tagPush());
        return saved;
    }

    @Transactional(readOnly = true)
    public Build get(long buildId) {
        return builds.findById(buildId)
            .orElseThrow(() -> ApiException.notFound("BUILD_NOT_FOUND", "构建不存在: " + buildId));
    }

    /**
     * 按 (项目, 构建号) 查构建：构建号只在项目内唯一，界面与 URL 都用它，
     * 不用全局自增 id（否则 /projects/2/builds/1 会指到别的项目的构建）。
     */
    @Transactional(readOnly = true)
    public Build getByNo(long projectId, long buildNo) {
        if (buildNo <= 0 || buildNo > Integer.MAX_VALUE) {
            throw ApiException.notFound("BUILD_NOT_FOUND",
                "构建不存在: 项目 " + projectId + " #" + buildNo);
        }
        return builds.findByProjectIdAndBuildNo(projectId, (int) buildNo)
            .orElseThrow(() -> ApiException.notFound("BUILD_NOT_FOUND",
                "构建不存在: 项目 " + projectId + " #" + buildNo));
    }

    public Build requireBuild(long buildId) {
        return get(buildId);
    }

    @Transactional(readOnly = true)
    public List<BuildStage> stagesOf(long buildId) {
        return stages.findByBuildIdOrderByIdAsc(buildId);
    }

    @Transactional(readOnly = true)
    public List<StageResponse> stageResponses(long buildId) {
        return stagesOf(buildId).stream().map(StageResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public BuildResponse response(long buildId) {
        Build build = get(buildId);
        String slug = projects.findById(build.getProjectId())
            .map(Project::getSlug).orElse(null);
        return BuildResponse.of(build, stageResponses(buildId), slug);
    }

    @Transactional(readOnly = true)
    public Page<Build> page(Long projectId, BuildStatus status, Pageable pageable) {
        if (projectId != null && status != null) {
            return builds.findByProjectIdAndStatus(projectId, status, pageable);
        }
        if (projectId != null) {
            return builds.findByProjectId(projectId, pageable);
        }
        if (status != null) {
            return builds.findByStatus(status, pageable);
        }
        return builds.findAll(pageable);
    }

    @Transactional(readOnly = true)
    public Page<BuildResponse> pageResponses(Long projectId, BuildStatus status, Pageable pageable) {
        Page<Build> page = page(projectId, status, pageable);
        List<Long> projectIds = page.getContent().stream()
            .map(Build::getProjectId).distinct().toList();
        Map<Long, String> slugs = projects.findAllById(projectIds).stream()
            .collect(Collectors.toMap(Project::getId, Project::getSlug));
        return page.map(build -> BuildResponse.of(build, List.of(), slugs.get(build.getProjectId())));
    }

    @Transactional
    public Build cancel(long buildId) {
        Build build = get(buildId);
        if (build.getStatus().terminal()) {
            throw ApiException.conflict("BUILD_NOT_CANCELLABLE", "构建已结束: " + build.getStatus());
        }
        if (build.getStatus() == BuildStatus.QUEUED) {
            LocalDateTime now = LocalDateTime.now();
            build.setStatus(BuildStatus.CANCELLED);
            build.setErrorMessage("构建在排队阶段被取消");
            build.setFinishedAt(now);
            builds.save(build);
            skipPending(buildId, now);
        } else {
            cancellations.requestCancel(buildId);
        }
        return build;
    }

    @Transactional
    public void startRunning(long buildId) {
        Build build = get(buildId);
        if (build.getStatus() != BuildStatus.QUEUED) {
            return;
        }
        build.setStatus(BuildStatus.RUNNING);
        build.setStartedAt(LocalDateTime.now());
        builds.save(build);
    }

    @Transactional
    public void startStage(long buildId, StageType type) {
        BuildStage stage = stage(buildId, type);
        stage.setStatus(StageStatus.RUNNING);
        stage.setStartedAt(LocalDateTime.now());
        stages.save(stage);

        Build build = get(buildId);
        build.setCurrentStage(type);
        builds.save(build);
    }

    @Transactional
    public void finishStage(long buildId, StageType type, StageStatus status,
                            Integer exitCode, String message) {
        BuildStage stage = stage(buildId, type);
        stage.setStatus(status);
        stage.setExitCode(exitCode);
        stage.setMessage(truncate(message));
        stage.setFinishedAt(LocalDateTime.now());
        stages.save(stage);
    }

    @Transactional
    public void applyArtifacts(long buildId, String pomVersion, String commitSha,
                               String commitSubject, String tagName, String imageRef,
                               String artifactPath) {
        Build build = get(buildId);
        if (pomVersion != null) {
            build.setPomVersion(pomVersion);
        }
        if (commitSha != null) {
            build.setCommitSha(commitSha);
        }
        if (commitSubject != null) {
            build.setCommitMessage(truncateField(commitSubject, 1000));
        }
        if (tagName != null) {
            build.setTagName(tagName);
        }
        if (imageRef != null) {
            build.setImageRef(imageRef);
        }
        if (artifactPath != null) {
            build.setArtifactPath(artifactPath);
        }
        builds.save(build);
    }

    @Transactional
    public void attachLog(long buildId, Path path) {
        Build build = get(buildId);
        build.setLogPath(path.toString());
        builds.save(build);
    }

    /**
     * 预留 tag 名：直接 flush，让 (project_id, tag_name) 唯一键立刻生效，
     * 冲突时抛 DataIntegrityViolationException 交给调用方重试。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reserveTag(long buildId, String tagName) {
        Build build = get(buildId);
        build.setTagName(tagName);
        builds.saveAndFlush(build);
    }

    @Transactional
    public void completeBuild(long buildId, BuildStatus status, StageType errorStage, String message) {
        Build build = get(buildId);
        if (build.getStatus().terminal()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        build.setStatus(status);
        build.setFinishedAt(now);
        if (build.getStartedAt() != null) {
            build.setDurationMs(Duration.between(build.getStartedAt(), now).toMillis());
        }
        if (errorStage != null) {
            build.setErrorStage(errorStage);
            build.setCurrentStage(errorStage);
        }
        if (message != null) {
            build.setErrorMessage(truncate(message));
        }
        builds.save(build);
        skipPending(buildId, now);
    }

    @Transactional
    public RecoveryResult recover() {
        LocalDateTime now = LocalDateTime.now();
        List<Build> running = builds.findByStatus(BuildStatus.RUNNING);
        for (Build build : running) {
            StageType stage = build.getCurrentStage();
            build.setStatus(BuildStatus.INTERRUPTED);
            build.setErrorStage(stage);
            build.setErrorMessage("应用重启，构建在阶段 "
                + (stage == null ? "未知" : stage.name()) + " 中断");
            build.setFinishedAt(now);
            if (build.getStartedAt() != null) {
                build.setDurationMs(Duration.between(build.getStartedAt(), now).toMillis());
            }
            builds.save(build);
            if (stage != null) {
                stages.findByBuildIdAndStage(build.getId(), stage).ifPresent(current -> {
                    current.setStatus(StageStatus.FAILED);
                    current.setMessage("INTERRUPTED: 应用重启");
                    current.setFinishedAt(now);
                    stages.save(current);
                });
            }
            skipPending(build.getId(), now);
        }
        List<Long> queued = builds.findByStatus(BuildStatus.QUEUED).stream()
            .map(Build::getId).toList();
        return new RecoveryResult(running.size(), queued);
    }

    private void skipPending(long buildId, LocalDateTime now) {
        for (BuildStage stage : stages.findByBuildIdAndStatus(buildId, StageStatus.PENDING)) {
            stage.setStatus(StageStatus.SKIPPED);
            stage.setMessage("前序阶段未完成");
            stage.setFinishedAt(now);
            stages.save(stage);
        }
    }

    private BuildStage stage(long buildId, StageType type) {
        return stages.findByBuildIdAndStage(buildId, type)
            .orElseThrow(() -> ApiException.notFound("BUILD_STAGE_NOT_FOUND",
                "阶段不存在: " + buildId + "/" + type));
    }

    // 注意：这里只是展示用分支名（空则显示 main）。
    // CloneStage 传给 prepareWorkspace 的 ref 必须是「原始请求分支（可空）」或
    // 「project.getDefaultBranch()（可空）」，两者都为空才由 GitService 回落 main→master。
    // 若把这里默认出来的 "main" 当 ref 传下去，默认分支是 master 的仓库会永远构建失败。
    private static String resolveBranch(Project project, String requested) {
        if (requested != null && !requested.isBlank()) {
            return requested.trim();
        }
        return blankToDefault(project.getDefaultBranch(), "main");
    }

    private static String blankToDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String truncate(String value) {
        return truncateField(value, MESSAGE_LIMIT);
    }

    private static String truncateField(String value, int limit) {
        if (value == null) {
            return null;
        }
        return value.length() <= limit ? value : value.substring(0, limit);
    }

    public record RecoveryResult(int interrupted, List<Long> queued) {
    }
}
