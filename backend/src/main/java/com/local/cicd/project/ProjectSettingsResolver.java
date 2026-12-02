package com.local.cicd.project;

import com.local.cicd.registry.RegistryView;
import org.springframework.stereotype.Component;

@Component
public class ProjectSettingsResolver {

    public ResolvedProjectSettings resolve(Project p, RegistryView registry) {
        String imageName = orDefault(p.getImageName(), p.getSlug());
        String imageRepo = registry == null
            ? imageName
            : registry.host() + "/" + orDefault(registry.namespace(), p.getSlug()) + "/" + imageName;

        return new ResolvedProjectSettings(
            p.getSlug(),
            orDefault(p.getDefaultBranch(), "main"),
            buildCommand(p),
            orDefault(p.getJarGlob(), "target/*.jar"),
            p.getModulePath(),
            orDefault(p.getDockerfilePath(), "Dockerfile"),
            orDefault(p.getComposePath(), "docker-compose.yml"),
            imageRepo,
            orDefault(p.getTagPushEnabled(), true),
            orDefault(p.getDeployEnabled(), true),
            orDefault(p.getEnvName(), "prod"));
    }

    private String buildCommand(Project p) {
        if (p.getBuildCommand() != null && !p.getBuildCommand().isBlank()) {
            return p.getBuildCommand();
        }
        String module = p.getModulePath() == null || p.getModulePath().isBlank()
            ? ""
            : " -pl " + p.getModulePath() + " -am";
        return "mvn -B -DskipTests -Dfile.encoding=UTF-8" + module + " clean package";
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static boolean orDefault(Boolean value, boolean fallback) {
        return value == null ? fallback : value;
    }
}
