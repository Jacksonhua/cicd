package com.local.cicd.config.dto;

import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigFormat;
import com.local.cicd.config.ConfigOutput;

public record ConfigOutputResponse(
    Long id, String name, ConfigFormat format, ConfigAnchor anchor,
    String targetPath, String template, Boolean enabled, Integer sort
) {
    public static ConfigOutputResponse from(ConfigOutput o) {
        return new ConfigOutputResponse(o.getId(), o.getName(), o.getFormat(), o.getAnchor(),
            o.getTargetPath(), o.getTemplate(), o.getEnabled(), o.getSort());
    }
}
