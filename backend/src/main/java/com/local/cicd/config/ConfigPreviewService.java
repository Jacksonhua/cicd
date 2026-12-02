package com.local.cicd.config;

import com.local.cicd.common.Masker;
import com.local.cicd.config.dto.PreviewFile;
import com.local.cicd.config.dto.PreviewResponse;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.registry.RegistryView;
import com.local.cicd.variable.RenderedVariable;
import com.local.cicd.variable.VariableService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConfigPreviewService {

    private final ProjectService projectService;
    private final ProjectSettingsResolver resolver;
    private final VariableService variableService;
    private final ConfigOutputService configOutputService;
    private final RendererRegistry rendererRegistry;
    private final RegistryRepository registryRepository;

    public ConfigPreviewService(ProjectService projectService,
                                ProjectSettingsResolver resolver,
                                VariableService variableService,
                                ConfigOutputService configOutputService,
                                RendererRegistry rendererRegistry,
                                RegistryRepository registryRepository) {
        this.projectService = projectService;
        this.resolver = resolver;
        this.variableService = variableService;
        this.configOutputService = configOutputService;
        this.rendererRegistry = rendererRegistry;
        this.registryRepository = registryRepository;
    }

    @Transactional(readOnly = true)
    public PreviewResponse preview(long projectId) {
        Project project = projectService.get(projectId);
        RegistryView registryView = null;
        if (project.getRegistryId() != null) {
            registryView = registryRepository.findById(project.getRegistryId())
                .map(r -> new RegistryView(r.getHost(), r.getNamespace()))
                .orElse(null);
        }
        ResolvedProjectSettings settings = resolver.resolve(project, registryView);

        List<RenderedVariable> variables = variableService.loadForRender(projectId);
        List<RenderedVariable> masked = variables.stream()
            .map(v -> v.secret()
                ? new RenderedVariable(v.key(), Masker.mask(v.value()), true)
                : v)
            .toList();

        List<PreviewFile> files = configOutputService
            .enabledFor(projectId, ConfigAnchor.DEPLOY).stream()
            .map(o -> new PreviewFile(
                o.getName(),
                o.getFormat(),
                o.getAnchor(),
                o.getTargetPath(),
                rendererRegistry.rendererFor(o.getFormat()).render(o.getTemplate(), masked)))
            .toList();

        List<Map<String, Object>> variableView = masked.stream()
            .map(v -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("key", v.key());
                m.put("value", v.value());
                m.put("secret", v.secret());
                return m;
            })
            .toList();

        return new PreviewResponse(settings.slug(), settings, variableView, files);
    }
}
