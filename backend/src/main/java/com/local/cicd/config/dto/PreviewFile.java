package com.local.cicd.config.dto;

import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigFormat;

public record PreviewFile(String name, ConfigFormat format, ConfigAnchor anchor,
                          String targetPath, String content) {
}
