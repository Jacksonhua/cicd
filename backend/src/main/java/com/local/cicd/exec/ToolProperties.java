package com.local.cicd.exec;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "cicd.tools")
public record ToolProperties(String git, String mvn, String docker) {
}
