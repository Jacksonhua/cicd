package com.local.cicd.pipeline;

import com.local.cicd.build.Build;
import com.local.cicd.build.BuildCancelRegistry;
import com.local.cicd.build.BuildContextFactory;
import com.local.cicd.build.BuildExecution;
import com.local.cicd.build.BuildService;
import com.local.cicd.build.BuildStatus;
import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class PipelineRunner implements BuildPipeline {

    private static final Logger log = LoggerFactory.getLogger(PipelineRunner.class);

    private final BuildService buildService;
    private final BuildContextFactory contextFactory;
    private final StageRegistry stageRegistry;
    private final BuildCancelRegistry cancellations;
    private final boolean allowMissingStages;

    public PipelineRunner(BuildService buildService,
                          BuildContextFactory contextFactory,
                          StageRegistry stageRegistry,
                          BuildCancelRegistry cancellations,
                          @Value("${cicd.pipeline.allow-missing-stages:false}") boolean allowMissingStages) {
        this.buildService = buildService;
        this.contextFactory = contextFactory;
        this.stageRegistry = stageRegistry;
        this.cancellations = cancellations;
        this.allowMissingStages = allowMissingStages;
    }

    @Override
    public void run(long buildId) {
        Build build = buildService.requireBuild(buildId);
        if (build.getStatus() != BuildStatus.QUEUED) {
            log.debug("构建 {} 当前状态 {}，跳过执行", buildId, build.getStatus());
            return;
        }
        cancellations.arm(buildId);
        BuildExecution execution = null;
        try {
            execution = contextFactory.create(build);
            BuildContext ctx = execution.context();
            buildService.startRunning(buildId);
            buildService.attachLog(buildId, ctx.getLog().path());
            ctx.getLog().line("构建 #" + ctx.getBuildNo() + " 开始，分支 "
                + nullToDash(ctx.getTriggerBranch()) + "，提交 "
                + nullToDash(ctx.getTriggerCommit()));
            runStages(ctx);
        } catch (RuntimeException e) {
            String message = describe(e);
            if (execution != null) {
                execution.context().getLog().line("流水线异常中止: " + message);
            }
            buildService.completeBuild(buildId, BuildStatus.FAILED, null,
                "流水线异常中止: " + message);
        } finally {
            if (execution != null) {
                execution.close();
            }
            cancellations.clear(buildId);
        }
    }

    private void runStages(BuildContext ctx) {
        long buildId = ctx.getBuildId();
        StageType[] all = StageType.values();

        for (int index = 0; index < all.length; index++) {
            StageType type = all[index];
            if (cancellations.isCancelled(buildId)) {
                ctx.getLog().stage(type, StageStatus.CANCELLED, "构建已取消");
                buildService.completeBuild(buildId, BuildStatus.CANCELLED, type,
                    "构建在阶段 " + type + " 前被取消");
                return;
            }
            buildService.startStage(buildId, type);
            ctx.setCurrentStage(type);

            Optional<Stage> implementation = stageRegistry.find(type);
            if (implementation.isEmpty()) {
                if (!allowMissingStages) {
                    String message = "阶段未注册: " + type + "（检查 Stage Bean 是否被扫描到）";
                    ctx.getLog().stage(type, StageStatus.FAILED, message);
                    buildService.finishStage(buildId, type, StageStatus.FAILED, null, message);
                    buildService.completeBuild(buildId, BuildStatus.FAILED, type, message);
                    return;
                }
                String message = "阶段未在本里程碑实现";
                ctx.getLog().stage(type, StageStatus.SKIPPED, message);
                buildService.finishStage(buildId, type, StageStatus.SKIPPED, null, message);
                continue;
            }

            StageResult result;
            try {
                result = implementation.get().run(ctx);
            } catch (Exception e) {
                Integer exitCode = takeExitCode(ctx);
                String message = describe(e);
                if (cancellations.isCancelled(buildId)) {
                    ctx.getLog().stage(type, StageStatus.CANCELLED, message);
                    buildService.finishStage(buildId, type, StageStatus.CANCELLED, exitCode, message);
                    buildService.completeBuild(buildId, BuildStatus.CANCELLED, type,
                        "构建在阶段 " + type + " 被取消");
                } else {
                    ctx.getLog().stage(type, StageStatus.FAILED, message);
                    buildService.finishStage(buildId, type, StageStatus.FAILED, exitCode, message);
                    buildService.completeBuild(buildId, BuildStatus.FAILED, type, message);
                }
                return;
            }

            Integer exitCode = takeExitCode(ctx);
            StageStatus status = result.status() == null ? StageStatus.SUCCESS : result.status();
            ctx.getLog().stage(type, status, result.message());
            buildService.finishStage(buildId, type, status, exitCode, result.message());
            buildService.applyArtifacts(buildId, ctx.getPomVersion(), ctx.getCommitSha(),
                ctx.getCommitSubject(), ctx.getTag(), ctx.getImageRef(), ctx.getJarPath());

            if (status == StageStatus.FAILED || status == StageStatus.CANCELLED) {
                BuildStatus terminal = status == StageStatus.CANCELLED
                    ? BuildStatus.CANCELLED : BuildStatus.FAILED;
                buildService.completeBuild(buildId, terminal, type, result.message());
                return;
            }
        }

        ctx.getLog().line("全部阶段结束，构建成功");
        buildService.completeBuild(buildId, BuildStatus.SUCCESS, null, null);
    }

    private static Integer takeExitCode(BuildContext ctx) {
        String raw = ctx.getAttributes().remove("exitCode");
        if (raw == null) {
            return null;
        }
        try {
            return Integer.valueOf(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String describe(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    private static String nullToDash(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }
}
