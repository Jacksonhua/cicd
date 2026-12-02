package com.local.cicd.config.dto;

import com.local.cicd.project.ResolvedProjectSettings;
import java.util.List;
import java.util.Map;

public record PreviewResponse(
    String slug,
    ResolvedProjectSettings settings,
    List<Map<String, Object>> variables,
    List<PreviewFile> files
) {
}
