package com.local.cicd.pipeline.stage;

import com.local.cicd.build.StageType;
import com.local.cicd.deploy.ComposeResolver;
import com.local.cicd.deploy.ComposeService;
import com.local.cicd.deploy.ComposeSource;
import com.local.cicd.deploy.DeployConfigWriter;
import com.local.cicd.deploy.DeployDirectoryWriter;
import com.local.cicd.deploy.DeployException;
import com.local.cicd.deploy.DeployRecordService;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.Stage;
import com.local.cicd.pipeline.StageResult;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.variable.RenderedVariable;
import com.local.cicd.variable.VariableService;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * S6：确保部署目录 → 写 compose → 写配置输出 → 写 .env → compose config -q → 写 deploy_record。
 * 校验放在写记录之前：语法错就不该留下一条"准备完成"的记录。
 */
@Component
public class PrepareStage implements Stage {

    private final VariableService variableService;
    private final ComposeResolver composeResolver;
    private final DeployDirectoryWriter directoryWriter;
    private final ComposeService composeService;
    private final DeployRecordService records;

    public PrepareStage(VariableService variableService, ComposeResolver composeResolver,
                        DeployDirectoryWriter directoryWriter, ComposeService composeService,
                        DeployRecordService records) {
        this.variableService = variableService;
        this.composeResolver = composeResolver;
        this.directoryWriter = directoryWriter;
        this.composeService = composeService;
        this.records = records;
    }

    @Override
    public StageType type() {
        return StageType.PREPARE;
    }

    @Override
    public StageResult run(BuildContext ctx) {
        Project project = ctx.getProject();
        ResolvedProjectSettings settings = ctx.getSettings();
        long projectId = project.getId();

        List<RenderedVariable> variables = variableService.loadForRender(projectId);
        List<RenderedVariable> masked = DeployConfigWriter.mask(variables);

        ComposeSource compose = composeResolver.resolve(project, ctx.getWorkspace(), variables);
        ComposeSource composeMasked = composeResolver.resolve(project, ctx.getWorkspace(), masked);

        DeployDirectoryWriter.Result result =
            directoryWriter.write(project, settings, compose, composeMasked, variables);
        ctx.setDeployDir(result.deployDir());
        ctx.getLog().line("部署目录: " + result.deployDir());
        ctx.getLog().line("compose 来源: " + result.composeOrigin()
            + " → " + result.composeFile().getFileName());

        CommandResult check = composeService.validate(
            result.deployDir(), settings.slug(), ctx.getLog()::line);
        if (!check.success()) {
            throw new DeployException("docker compose config 校验失败 (exit="
                + check.exitCode() + "): " + ComposeService.tail(check.output(), 1200));
        }

        records.start(projectId, ctx.getBuildId(), ctx.getImageRef(),
            result.configSnapshot(), result.composeSnapshot());

        return StageResult.ok("配置与 compose 已就绪: " + result.deployDir());
    }
}
