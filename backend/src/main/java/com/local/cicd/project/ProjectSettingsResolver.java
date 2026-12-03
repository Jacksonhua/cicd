package com.local.cicd.project;

import com.local.cicd.common.RegistryHost;
import com.local.cicd.registry.RegistryView;
import org.springframework.stereotype.Component;

@Component
public class ProjectSettingsResolver {

    public ResolvedProjectSettings resolve(Project p, RegistryView registry) {
        String imageName = orDefault(p.getImageName(), p.getSlug());
        String modulePath = normalizeModulePath(p.getModulePath());
        String imageRepo = registry == null
            ? imageName
            : RegistryHost.normalize(registry.host()) + "/"
                + orDefault(registry.namespace(), p.getSlug()) + "/" + imageName;

        return new ResolvedProjectSettings(
            p.getSlug(),
            orDefault(p.getDefaultBranch(), "main"),
            buildCommand(p, modulePath),
            orDefault(p.getJarGlob(), "target/*.jar"),
            modulePath,
            orDefault(p.getDockerfilePath(), "Dockerfile"),
            orDefault(p.getComposePath(), "docker-compose.yml"),
            imageRepo,
            orDefault(p.getTagPushEnabled(), true),
            orDefault(p.getDeployEnabled(), true),
            orDefault(p.getEnvName(), "prod"));
    }

    private String buildCommand(Project p, String modulePath) {
        if (hasText(p.getBuildCommand())) {
            return p.getBuildCommand();
        }
        String module = modulePath == null ? "" : " -pl " + modulePath + " -am";
        return "mvn -B -DskipTests -Dfile.encoding=UTF-8" + module + " clean package";
    }

    /**
     * 模块路径一律按"仓库内相对路径"解释。用户习惯写成 {@code /backend} 或 {@code backend/}，
     * 去掉首尾分隔符后与 {@code backend} 等价；不能因为多打一个斜杠就让整个 CLONE 阶段失败。
     * 真正越界的写法（{@code ../x}、盘符）仍交给 PathGuard 拒绝。
     */
    static String normalizeModulePath(String value) {
        if (!hasText(value)) {
            return null;
        }
        String path = value.trim().replace('\\', '/');
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        if (path.isEmpty() || ".".equals(path)) {
            return null;
        }
        return path;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String orDefault(String value, String fallback) {
        return hasText(value) ? value : fallback;
    }

    private static boolean orDefault(Boolean value, boolean fallback) {
        return value == null ? fallback : value;
    }
}
