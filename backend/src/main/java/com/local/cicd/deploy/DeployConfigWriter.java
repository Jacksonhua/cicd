package com.local.cicd.deploy;

import com.local.cicd.common.Masker;
import com.local.cicd.common.PathGuard;
import com.local.cicd.config.ConfigOutput;
import com.local.cicd.config.RendererRegistry;
import com.local.cicd.variable.RenderedVariable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 把 anchor=DEPLOY 的配置输出渲染到部署目录。文件里是真实值，快照里是脱敏值。
 */
@Component
public class DeployConfigWriter {

    private final RendererRegistry renderers;

    public DeployConfigWriter(RendererRegistry renderers) {
        this.renderers = renderers;
    }

    public List<WrittenFile> write(Path deployDir, List<ConfigOutput> outputs,
                                   List<RenderedVariable> variables) {
        Path base = deployDir.toAbsolutePath().normalize();
        List<WrittenFile> written = new ArrayList<>();
        for (ConfigOutput output : outputs) {
            Path target = PathGuard.resolveInside(base, output.getTargetPath());
            writeText(target, renderers.rendererFor(output.getFormat())
                .render(output.getTemplate(), variables));
            written.add(new WrittenFile(output.getName(), output.getTargetPath(),
                renderers.rendererFor(output.getFormat())
                    .render(output.getTemplate(), mask(variables))));
        }
        return written;
    }

    public static List<RenderedVariable> mask(List<RenderedVariable> variables) {
        return variables.stream()
            .map(v -> v.secret()
                ? new RenderedVariable(v.key(), Masker.mask(v.value()), true)
                : v)
            .toList();
    }

    /** 兜底：不论文本怎么来的，已知敏感值一律替换掉 */
    public static String scrub(String text, List<RenderedVariable> variables) {
        if (text == null) {
            return null;
        }
        String out = text;
        for (RenderedVariable variable : variables) {
            if (variable.secret() && variable.value() != null && !variable.value().isEmpty()) {
                out = out.replace(variable.value(), Masker.MASK);
            }
        }
        return out;
    }

    static void writeText(Path target, String content) {
        try {
            Files.createDirectories(target.getParent());
            Files.writeString(target, content, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw new DeployException("写入文件失败: " + target, e);
        }
    }

    public record WrittenFile(String name, String targetPath, String maskedContent) {
    }
}
