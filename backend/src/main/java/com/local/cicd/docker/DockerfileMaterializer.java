package com.local.cicd.docker;

import com.local.cicd.common.PathGuard;
import com.local.cicd.project.DockerfileMode;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.springframework.stereotype.Component;

@Component
public class DockerfileMaterializer {

    /**
     * REPO：沿用仓库里的 Dockerfile（缺失即失败）。
     * OVERRIDE：把平台内容写到同一位置，覆盖仓库文件。
     * 两种模式都返回同一处的绝对路径，交给 `docker build -f`。
     */
    public String materialize(Path workspace, Project project, ResolvedProjectSettings settings) {
        if (workspace == null) {
            throw new DockerfileException("工作区为空：CLONE 阶段未产出工作区，无法物化 Dockerfile");
        }
        Path target = PathGuard.resolveInside(workspace, settings.dockerfilePath());
        DockerfileMode mode = project.getDockerfileMode() == null
            ? DockerfileMode.REPO
            : project.getDockerfileMode();

        if (mode == DockerfileMode.OVERRIDE) {
            String content = project.getDockerfileContent();
            if (content == null || content.isBlank()) {
                throw new DockerfileException(
                    "dockerfileMode=OVERRIDE，但 dockerfile_content 为空；"
                        + "请填写 Dockerfile 内容，或把 dockerfileMode 改回 REPO");
            }
            write(target, normalizeToLf(content));
        } else if (!Files.isRegularFile(target)) {
            throw new DockerfileException("Dockerfile 不存在: " + target
                + "（约定为仓库根 Dockerfile；如需平台提供，请把 dockerfileMode 设为 OVERRIDE）");
        }

        return target.toString();
    }

    private static void write(Path target, String content) {
        try {
            Path parent = target.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(target, content, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw new DockerfileException("写入 Dockerfile 失败: " + target, e);
        }
    }

    /** Docker 按行解析 Dockerfile，统一 LF 避免 CRLF 下 `RUN a \` 续行出错。 */
    private static String normalizeToLf(String content) {
        return content.replace("\r\n", "\n").replace('\r', '\n');
    }
}
