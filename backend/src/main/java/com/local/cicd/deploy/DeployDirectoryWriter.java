package com.local.cicd.deploy;

import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigOutputService;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.variable.RenderedVariable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 部署目录的完整内容：docker-compose.yml + DEPLOY 锚点配置输出 + .env。
 * 工作区在构建结束后会被删掉，所以这里写的是内容，不是引用。
 */
@Component
public class DeployDirectoryWriter {

    static final int SNAPSHOT_LIMIT = 60_000;

    private final DeployPaths paths;
    private final ConfigOutputService configOutputs;
    private final DeployConfigWriter configWriter;
    private final EnvFileWriter envWriter;

    public DeployDirectoryWriter(DeployPaths paths, ConfigOutputService configOutputs,
                                 DeployConfigWriter configWriter, EnvFileWriter envWriter) {
        this.paths = paths;
        this.configOutputs = configOutputs;
        this.configWriter = configWriter;
        this.envWriter = envWriter;
    }

    public Result write(Project project, ResolvedProjectSettings settings,
                        ComposeSource compose, ComposeSource composeMasked,
                        List<RenderedVariable> variables) {
        Path deployDir = paths.deployDir(settings.slug());
        try {
            Files.createDirectories(deployDir);
        } catch (IOException e) {
            throw new DeployException("无法创建部署目录: " + deployDir, e);
        }

        Path composeFile = deployDir.resolve(ComposeResolver.DEPLOY_FILE_NAME);
        DeployConfigWriter.writeText(composeFile, compose.content());

        List<DeployConfigWriter.WrittenFile> files = configWriter.write(deployDir,
            configOutputs.enabledFor(project.getId(), ConfigAnchor.DEPLOY), variables);
        EnvFileWriter.EnvFile env = envWriter.write(deployDir, variables, settings.envName());

        return new Result(deployDir, composeFile, compose.origin(),
            configSnapshot(env, files, variables),
            truncate(DeployConfigWriter.scrub(composeMasked.content(), variables)));
    }

    private static String configSnapshot(EnvFileWriter.EnvFile env,
                                         List<DeployConfigWriter.WrittenFile> files,
                                         List<RenderedVariable> variables) {
        StringBuilder sb = new StringBuilder();
        appendBlock(sb, EnvFileWriter.FILE_NAME, env.maskedContent());
        files.forEach(f -> appendBlock(sb, f.targetPath(), f.maskedContent()));
        return truncate(DeployConfigWriter.scrub(sb.toString(), variables));
    }

    private static void appendBlock(StringBuilder sb, String name, String content) {
        sb.append("### ").append(name.replace('\\', '/')).append('\n').append(content);
        if (!content.endsWith("\n")) {
            sb.append('\n');
        }
    }

    static String truncate(String text) {
        if (text == null || text.length() <= SNAPSHOT_LIMIT) {
            return text;
        }
        return text.substring(0, SNAPSHOT_LIMIT) + "\n…(truncated)";
    }

    public record Result(Path deployDir, Path composeFile, String composeOrigin,
                         String configSnapshot, String composeSnapshot) {
    }
}
