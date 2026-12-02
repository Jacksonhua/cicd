package com.local.cicd.config;

import com.local.cicd.common.ApiException;
import com.local.cicd.common.PathGuard;
import com.local.cicd.config.dto.ConfigOutputRequest;
import com.local.cicd.project.ProjectService;
import java.nio.file.Path;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConfigOutputService {

    private final ConfigOutputRepository repository;
    private final ProjectService projectService;

    public ConfigOutputService(ConfigOutputRepository repository, ProjectService projectService) {
        this.repository = repository;
        this.projectService = projectService;
    }

    @Transactional(readOnly = true)
    public List<ConfigOutput> list(long projectId) {
        projectService.get(projectId);
        return repository.findByProjectIdOrderBySortAscIdAsc(projectId);
    }

    @Transactional(readOnly = true)
    public List<ConfigOutput> enabledFor(long projectId, ConfigAnchor anchor) {
        return repository.findByProjectIdAndEnabledTrueAndAnchorOrderBySortAscIdAsc(
            projectId, anchor);
    }

    @Transactional
    public ConfigOutput create(long projectId, ConfigOutputRequest request) {
        projectService.get(projectId);
        if (repository.existsByProjectIdAndName(projectId, request.name())) {
            throw ApiException.conflict("CONFIG_OUTPUT_NAME_TAKEN",
                "配置输出名称已存在: " + request.name());
        }
        ConfigOutput output = new ConfigOutput();
        output.setProjectId(projectId);
        apply(output, request);
        return repository.save(output);
    }

    @Transactional
    public ConfigOutput update(long projectId, long id, ConfigOutputRequest request) {
        projectService.get(projectId);
        ConfigOutput output = repository.findByIdAndProjectId(id, projectId)
            .orElseThrow(() -> ApiException.notFound("CONFIG_OUTPUT_NOT_FOUND",
                "配置输出不存在: " + id));
        if (repository.existsByProjectIdAndNameAndIdNot(projectId, request.name(), id)) {
            throw ApiException.conflict("CONFIG_OUTPUT_NAME_TAKEN",
                "配置输出名称已存在: " + request.name());
        }
        apply(output, request);
        return repository.save(output);
    }

    @Transactional
    public void delete(long projectId, long id) {
        projectService.get(projectId);
        ConfigOutput output = repository.findByIdAndProjectId(id, projectId)
            .orElseThrow(() -> ApiException.notFound("CONFIG_OUTPUT_NOT_FOUND",
                "配置输出不存在: " + id));
        repository.delete(output);
    }

    private void apply(ConfigOutput output, ConfigOutputRequest request) {
        PathGuard.resolveInside(Path.of("."), request.targetPath());

        if (request.format() == ConfigFormat.CUSTOM
            && (request.template() == null || request.template().isBlank())) {
            throw ApiException.badRequest("TEMPLATE_REQUIRED", "CUSTOM 格式必须提供 template");
        }

        output.setName(request.name());
        output.setFormat(request.format());
        output.setAnchor(request.anchor() == null ? ConfigAnchor.DEPLOY : request.anchor());
        output.setTargetPath(request.targetPath());
        output.setTemplate(request.format() == ConfigFormat.CUSTOM ? request.template() : null);
        output.setEnabled(request.enabled());
        output.setSort(request.sort());
    }
}
