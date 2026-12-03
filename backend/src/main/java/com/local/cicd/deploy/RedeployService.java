package com.local.cicd.deploy;

import com.local.cicd.common.ApiException;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.registry.RegistryView;
import com.local.cicd.variable.RenderedVariable;
import com.local.cicd.variable.VariableService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 用历史镜像重部署：重写部署目录，compose config -q，再 up。不产生新 build / 新 tag。
 */
@Service
public class RedeployService {

    private final ProjectService projectService;
    private final ProjectSettingsResolver settingsResolver;
    private final RegistryRepository registryRepository;
    private final VariableService variableService;
    private final BuildImageLookup buildLookup;
    private final DeployPaths paths;
    private final ComposeResolver composeResolver;
    private final DeployDirectoryWriter directoryWriter;
    private final ComposeService composeService;
    private final DeployRecordService records;

    public RedeployService(ProjectService projectService,
                           ProjectSettingsResolver settingsResolver,
                           RegistryRepository registryRepository,
                           VariableService variableService,
                           BuildImageLookup buildLookup,
                           DeployPaths paths,
                           ComposeResolver composeResolver,
                           DeployDirectoryWriter directoryWriter,
                           ComposeService composeService,
                           DeployRecordService records) {
        this.projectService = projectService;
        this.settingsResolver = settingsResolver;
        this.registryRepository = registryRepository;
        this.variableService = variableService;
        this.buildLookup = buildLookup;
        this.paths = paths;
        this.composeResolver = composeResolver;
        this.directoryWriter = directoryWriter;
        this.composeService = composeService;
        this.records = records;
    }

    public DeployRecord redeploy(long projectId, long buildId) {
        Project project = projectService.get(projectId);
        BuildImageLookup.BuildImage build = buildLookup.find(buildId)
            .filter(candidate -> candidate.projectId() == projectId)
            .orElseThrow(() -> ApiException.notFound("BUILD_NOT_FOUND",
                "构建不存在: " + buildId));
        if (build.imageRef() == null || build.imageRef().isBlank()) {
            throw ApiException.conflict("PREFLIGHT_FAILED",
                "构建 #" + build.buildNo() + " 没有镜像，无法重部署");
        }

        ResolvedProjectSettings settings = settingsResolver.resolve(project, registryView(project));
        Path workspace = paths.workspaceDir(settings.slug(), build.buildNo());
        List<RenderedVariable> variables = variableService.loadForRender(projectId);
        List<RenderedVariable> masked = DeployConfigWriter.mask(variables);

        DeployDirectoryWriter.Result files = directoryWriter.write(project, settings,
            composeFor(project, workspace, variables),
            composeFor(project, workspace, masked),
            variables);

        DeployRecord record = records.start(projectId, buildId, build.imageRef(),
            files.configSnapshot(), files.composeSnapshot());

        CommandResult check = composeService.validate(files.deployDir(), settings.slug(), line -> { });
        if (!check.success()) {
            return records.finish(projectId, buildId, build.imageRef(), DeployStatus.FAILED,
                "compose config 校验失败 (exit=" + check.exitCode() + "): "
                    + ComposeService.tail(check.output(), 1200));
        }

        CommandResult up = composeService.up(files.deployDir(), settings.slug(), line -> { });
        if (!up.success()) {
            return records.finish(projectId, buildId, build.imageRef(), DeployStatus.FAILED,
                "compose up 失败 (exit=" + up.exitCode() + "): "
                    + ComposeService.tail(up.output(), 1200));
        }
        return records.finish(projectId, buildId, build.imageRef(), DeployStatus.SUCCESS,
            "已用历史镜像 " + build.imageRef() + " 重新部署");
    }

    private ComposeSource composeFor(Project project, Path workspace,
                                     List<RenderedVariable> variables) {
        if (project.getComposeMode() == ComposeMode.OVERRIDE) {
            return composeResolver.resolve(project, workspace, variables);
        }
        Path deployed = paths.deployDir(project.getSlug()).resolve(ComposeResolver.DEPLOY_FILE_NAME);
        if (Files.isRegularFile(deployed)) {
            return new ComposeSource("deploy/" + ComposeResolver.DEPLOY_FILE_NAME,
                read(deployed), false);
        }
        if (workspace != null && Files.isDirectory(workspace)) {
            return composeResolver.resolve(project, workspace, variables);
        }
        throw ApiException.conflict("PREFLIGHT_FAILED",
            "部署目录与工作区都没有 compose 文件，请先跑一次完整构建");
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new DeployException("读取部署目录的 compose 失败: " + file, e);
        }
    }

    private RegistryView registryView(Project project) {
        if (project.getRegistryId() == null) {
            return null;
        }
        return registryRepository.findById(project.getRegistryId())
            .map(r -> new RegistryView(r.getHost(), r.getNamespace()))
            .orElse(null);
    }
}
