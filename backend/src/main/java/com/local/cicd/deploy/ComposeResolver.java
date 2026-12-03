package com.local.cicd.deploy;

import com.local.cicd.common.PathGuard;
import com.local.cicd.config.PlaceholderTemplate;
import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.Project;
import com.local.cicd.variable.RenderedVariable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class ComposeResolver {

    /** 部署目录里 compose 的固定文件名，compose 会自动发现它 */
    public static final String DEPLOY_FILE_NAME = "docker-compose.yml";

    /** AGENTS.md 规定的约定查找顺序 */
    static final List<String> CANDIDATES = List.of(
        "docker-compose.yml", "compose.yml", "docker-compose.yaml");

    public ComposeSource resolve(Project project, Path workspace, List<RenderedVariable> variables) {
        if (project.getComposeMode() == ComposeMode.OVERRIDE) {
            return override(project.getComposeContent(), variables);
        }
        return fromRepo(project.getComposePath(), workspace);
    }

    private ComposeSource fromRepo(String composePath, Path workspace) {
        if (workspace == null) {
            throw new DeployException("composeMode=REPO 但工作区不存在，无法读取 compose 文件");
        }
        if (composePath != null && !composePath.isBlank()) {
            Path file = PathGuard.resolveInside(workspace, composePath);
            return new ComposeSource(composePath, read(file), false);
        }
        for (String candidate : CANDIDATES) {
            Path file = PathGuard.resolveInside(workspace, candidate);
            if (Files.isRegularFile(file)) {
                return new ComposeSource(candidate, read(file), false);
            }
        }
        throw new DeployException(
            "仓库里找不到 compose 文件，已依次查找 " + String.join(" → ", CANDIDATES));
    }

    private ComposeSource override(String content, List<RenderedVariable> variables) {
        if (content == null || content.isBlank()) {
            throw new DeployException("composeMode=OVERRIDE 但 composeContent 为空");
        }
        Map<String, String> values = new LinkedHashMap<>();
        variables.forEach(v -> values.put(v.key(), v.value() == null ? "" : v.value()));
        return new ComposeSource("project.composeContent",
            PlaceholderTemplate.substitute(content, values), true);
    }

    private static String read(Path file) {
        if (!Files.isRegularFile(file)) {
            throw new DeployException("compose 文件不存在: " + file);
        }
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new DeployException("读取 compose 文件失败: " + file, e);
        }
    }
}
