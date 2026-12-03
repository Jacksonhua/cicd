package com.local.cicd.pipeline.stage;

import com.local.cicd.build.StageType;
import com.local.cicd.deploy.ComposeContainer;
import com.local.cicd.deploy.ComposeService;
import com.local.cicd.deploy.DeployException;
import com.local.cicd.deploy.DeployRecordService;
import com.local.cicd.deploy.DeployStatus;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.Stage;
import com.local.cicd.pipeline.StageResult;
import com.local.cicd.project.ResolvedProjectSettings;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * S7：compose up -d --remove-orphans，等 10 秒看容器状态。
 * 有容器没起来只报 WARNING 并记录容器名，绝不自动回滚。
 */
@Component
public class DeployStage implements Stage {

    static final Duration DEFAULT_SETTLE_DELAY = Duration.ofSeconds(10);

    private final ComposeService composeService;
    private final DeployRecordService records;
    private final Duration settleDelay;

    @Autowired
    public DeployStage(ComposeService composeService, DeployRecordService records) {
        this(composeService, records, DEFAULT_SETTLE_DELAY);
    }

    public DeployStage(ComposeService composeService, DeployRecordService records,
                       Duration settleDelay) {
        this.composeService = composeService;
        this.records = records;
        this.settleDelay = settleDelay;
    }

    @Override
    public StageType type() {
        return StageType.DEPLOY;
    }

    @Override
    public StageResult run(BuildContext ctx) {
        ResolvedProjectSettings settings = ctx.getSettings();
        long projectId = ctx.getProject().getId();

        if (!settings.deployEnabled()) {
            return finish(ctx, DeployStatus.SKIPPED, StageResult.skipped(
                "deploy_enabled=false，跳过容器启动"));
        }

        Path deployDir = ctx.getDeployDir();
        if (deployDir == null || !Files.isDirectory(deployDir)) {
            throw new DeployException("部署目录不存在，PREPARE 阶段未成功");
        }

        CommandResult up = composeService.up(deployDir, settings.slug(), ctx.getLog()::line);
        if (!up.success()) {
            String message = "docker compose up 失败 (exit=" + up.exitCode() + "): "
                + ComposeService.tail(up.output(), 1200);
            records.finish(projectId, ctx.getBuildId(), ctx.getImageRef(),
                DeployStatus.FAILED, message);
            throw new DeployException(message);
        }

        sleep(settleDelay);

        List<ComposeContainer> containers;
        try {
            containers = composeService.ps(deployDir, settings.slug(), ctx.getLog()::line);
        } catch (DeployException e) {
            return finish(ctx, DeployStatus.WARNING,
                StageResult.warning("容器已启动，但无法读取容器状态: " + e.getMessage()));
        }

        if (containers.isEmpty()) {
            return finish(ctx, DeployStatus.WARNING,
                StageResult.warning("compose ps 未返回任何容器，请检查 compose 服务定义"));
        }

        List<ComposeContainer> unhealthy = containers.stream()
            .filter(container -> !container.running())
            .toList();
        if (!unhealthy.isEmpty()) {
            String names = unhealthy.stream()
                .map(ComposeContainer::describe)
                .collect(Collectors.joining(", "));
            return finish(ctx, DeployStatus.WARNING,
                StageResult.warning("容器未运行: " + names));
        }

        return finish(ctx, DeployStatus.SUCCESS,
            StageResult.ok("已启动 " + containers.size() + " 个容器"));
    }

    private StageResult finish(BuildContext ctx, DeployStatus status, StageResult result) {
        records.finish(ctx.getProject().getId(), ctx.getBuildId(), ctx.getImageRef(),
            status, result.message());
        return result;
    }

    private static void sleep(Duration delay) {
        if (delay == null || delay.isZero() || delay.isNegative()) {
            return;
        }
        try {
            Thread.sleep(delay.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DeployException("等待容器状态时被中断");
        }
    }
}
