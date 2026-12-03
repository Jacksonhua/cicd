package com.local.cicd.deploy;

import com.local.cicd.common.CicdProperties;
import java.nio.file.Path;
import org.springframework.stereotype.Component;

@Component
public class DeployPaths {

    private final CicdProperties properties;

    public DeployPaths(CicdProperties properties) {
        this.properties = properties;
    }

    public Path home() {
        return Path.of(properties.home()).toAbsolutePath().normalize();
    }

    /** 永久目录：构建区可删，这里不能删 */
    public Path deployDir(String slug) {
        return home().resolve("deploy").resolve(slug);
    }

    /** 一次性工作区，只用于重部署时回捞 compose */
    public Path workspaceDir(String slug, long buildNo) {
        return home().resolve("workspaces").resolve(slug).resolve(Long.toString(buildNo));
    }
}
