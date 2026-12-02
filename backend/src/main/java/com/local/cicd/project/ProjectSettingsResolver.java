package com.local.cicd.project;

import com.local.cicd.registry.RegistryView;
import org.springframework.stereotype.Component;

@Component
public class ProjectSettingsResolver {

    public ResolvedProjectSettings resolve(Project p, RegistryView registry) {
        String imageName = orDefault(p.getImageName(), p.getSlug());
        String modulePath = blankToNull(p.getModulePath());
        String imageRepo = registry == null
            ? imageName
            : normalizeHost(registry.host()) + "/"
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

    /** registry 允许填 https://host/ 这种形式，拼镜像名前统一剥掉 scheme 和尾斜杠。 */
    static String normalizeHost(String host) {
        if (host == null) {
            return null;
        }
        String value = host.trim();
        if (value.startsWith("https://")) {
            value = value.substring("https://".length());
        } else if (value.startsWith("http://")) {
            value = value.substring("http://".length());
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String blankToNull(String value) {
        return hasText(value) ? value : null;
    }

    private static String orDefault(String value, String fallback) {
        return hasText(value) ? value : fallback;
    }

    private static boolean orDefault(Boolean value, boolean fallback) {
        return value == null ? fallback : value;
    }
}
