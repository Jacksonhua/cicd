package com.local.cicd.pipeline.stage;

import com.local.cicd.build.GitAuthProvider;
import com.local.cicd.build.StageType;
import com.local.cicd.common.PathGuard;
import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigOutput;
import com.local.cicd.config.ConfigOutputService;
import com.local.cicd.config.RendererRegistry;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandRunner;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.git.CloneResult;
import com.local.cicd.git.GitService;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.Stage;
import com.local.cicd.pipeline.StageException;
import com.local.cicd.pipeline.StageResult;
import com.local.cicd.variable.RenderedVariable;
import com.local.cicd.variable.VariableService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class CloneStage implements Stage {

    private final GitService gitService;
    private final GitAuthProvider gitAuthProvider;
    private final CommandRunner commandRunner;
    private final CommandResolver commandResolver;
    private final ConfigOutputService configOutputService;
    private final VariableService variableService;
    private final RendererRegistry rendererRegistry;

    public CloneStage(GitService gitService,
                      GitAuthProvider gitAuthProvider,
                      CommandRunner commandRunner,
                      CommandResolver commandResolver,
                      ConfigOutputService configOutputService,
                      VariableService variableService,
                      RendererRegistry rendererRegistry) {
        this.gitService = gitService;
        this.gitAuthProvider = gitAuthProvider;
        this.commandRunner = commandRunner;
        this.commandResolver = commandResolver;
        this.configOutputService = configOutputService;
        this.variableService = variableService;
        this.rendererRegistry = rendererRegistry;
    }

    @Override
    public StageType type() {
        return StageType.CLONE;
    }

    @Override
    public StageResult run(BuildContext ctx) {
        probeGit(ctx);

        String ref = resolveRef(ctx);
        // 先说清楚这一步在做什么：CLONE 阶段除了拉代码，还要读 pom 版本、写 BUILD 配置
        ctx.getLog().line("拉取代码: " + CommandSpec.maskText(ctx.getProject().getRepoUrl())
            + "（" + (ref == null ? "默认分支 main → master" : ref) + "）");
        CloneResult clone = gitService.prepareWorkspace(
            ctx.getBuildNo(),
            ctx.getSettings().slug(),
            ctx.getProject().getRepoUrl(),
            ref,
            ctx.getSettings().modulePath(),
            gitAuthProvider.forProject(ctx.getProject()));

        ctx.setWorkspace(clone.workspace());
        ctx.setPomVersion(clone.pomVersion());
        ctx.setCommitSha(clone.commitSha());
        ctx.setCommitSubject(clone.commitSubject());

        ctx.getLog().line("工作区: " + clone.workspace());
        ctx.getLog().line("pom 版本: " + clone.pomVersion());
        ctx.getLog().line("commit: " + clone.commitSha() + " " + clone.commitSubject());

        renderBuildOutputs(ctx);

        return StageResult.ok("commit " + clone.commitSha() + "，版本 " + clone.pomVersion());
    }

    private void probeGit(BuildContext ctx) {
        CommandResult probe = commandRunner.run(
            CommandSpec.of(Path.of("."), commandResolver.git(), "--version")
                .withTimeout(Duration.ofSeconds(30)),
            line -> ctx.getLog().line(line));
        if (!probe.success()) {
            throw new StageException("git 不可用（请在 cicd.tools.git 指定路径）: " + probe.output());
        }
        ctx.getLog().line("git: " + probe.output().trim());
    }

    /**
     * 契约 §9：没有显式 commit / 分支时，必须把 {@code project.getDefaultBranch()} 的**原值**
     * 交给 GitService（可能为 null），由它按 main → master 回落。
     * 不能传已被默认成 main 的 {@code settings.branch()}，否则只有 master 的仓库永远克隆失败。
     */
    private static String resolveRef(BuildContext ctx) {
        return resolveRef(ctx.getTriggerCommit(), ctx.getTriggerBranch(),
            ctx.getProject().getDefaultBranch());
    }

    static String resolveRef(String commit, String branch, String projectDefaultBranch) {
        if (commit != null && !commit.isBlank()) {
            return commit.trim();
        }
        if (branch != null && !branch.isBlank()) {
            return branch.trim();
        }
        return projectDefaultBranch;
    }

    private void renderBuildOutputs(BuildContext ctx) {
        List<ConfigOutput> outputs = configOutputService.enabledFor(
            ctx.getProject().getId(), ConfigAnchor.BUILD);
        if (outputs.isEmpty()) {
            return;
        }
        List<RenderedVariable> variables = variableService.loadForRender(ctx.getProject().getId());

        for (ConfigOutput output : outputs) {
            Path target = PathGuard.resolveInside(ctx.getWorkspace(), output.getTargetPath());
            try {
                if (target.getParent() != null) {
                    Files.createDirectories(target.getParent());
                }
                String content = rendererRegistry.rendererFor(output.getFormat())
                    .render(output.getTemplate(), variables);
                Files.writeString(target, content, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new StageException("写入 BUILD 配置失败: " + output.getTargetPath(), e);
            }
            ctx.getLog().line("写入 BUILD 配置: " + output.getTargetPath());
        }
    }
}
