package com.local.cicd.deploy;

import com.local.cicd.config.ConfigFormat;
import com.local.cicd.config.RendererRegistry;
import com.local.cicd.variable.RenderedVariable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 生成/合并部署目录的 .env。.env 是给 compose 做变量替换用的，
 * 与 env_file（把变量注入容器环境）是两回事，不要混。
 */
@Component
public class EnvFileWriter {

    public static final String FILE_NAME = ".env";

    private static final String PROFILE_KEY = "spring.profiles.active";
    private static final String DEFAULT_PROFILE = "prod";

    private final RendererRegistry renderers;

    public EnvFileWriter(RendererRegistry renderers) {
        this.renderers = renderers;
    }

    public EnvFile write(Path deployDir, List<RenderedVariable> variables, String envName) {
        String profile = envName == null || envName.isBlank() ? DEFAULT_PROFILE : envName.trim();

        List<RenderedVariable> effective = new ArrayList<>();
        for (RenderedVariable variable : variables) {
            if (!PROFILE_KEY.equals(variable.key())) {
                effective.add(variable);
            }
        }
        effective.add(new RenderedVariable(PROFILE_KEY, profile, false));

        String rendered = render(renderers, effective);
        Path file = deployDir.resolve(FILE_NAME);
        String existing = readIfExists(file);
        DeployConfigWriter.writeText(file, merge(existing, rendered));

        String masked = DeployConfigWriter.scrub(
            merge(existing, render(renderers, DeployConfigWriter.mask(effective))), variables);
        return new EnvFile(file, masked);
    }

    private static String render(RendererRegistry renderers, List<RenderedVariable> variables) {
        return renderers.rendererFor(ConfigFormat.ENV).render(null, variables);
    }

    static String merge(String existing, String rendered) {
        Map<String, String> pending = entries(rendered);
        List<String> lines = new ArrayList<>();
        Set<String> replaced = new LinkedHashSet<>();

        for (String line : lines(existing)) {
            String key = keyOf(line);
            if (key == null || !pending.containsKey(key)) {
                lines.add(line);
            } else if (replaced.add(key)) {
                lines.add(pending.get(key));
            }
        }
        pending.forEach((key, line) -> {
            if (!replaced.contains(key)) {
                lines.add(line);
            }
        });

        while (!lines.isEmpty() && lines.get(lines.size() - 1).isBlank()) {
            lines.remove(lines.size() - 1);
        }
        StringBuilder out = new StringBuilder();
        lines.forEach(line -> out.append(line).append('\n'));
        return out.toString();
    }

    private static Map<String, String> entries(String content) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String line : normalize(content).split("\n", -1)) {
            String key = keyOf(line);
            if (key != null) {
                map.putIfAbsent(key, line);
            }
        }
        return map;
    }

    private static String keyOf(String line) {
        if (line == null) {
            return null;
        }
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("#")) {
            return null;
        }
        int equals = trimmed.indexOf('=');
        return equals <= 0 ? null : trimmed.substring(0, equals).trim();
    }

    /**
     * 按行拆开；末尾的换行符只表示行终止，不额外产生一行空行，
     * 否则新追加的键前面会多出空行。
     */
    private static List<String> lines(String text) {
        String normalized = normalize(text);
        if (normalized.isEmpty()) {
            return new ArrayList<>();
        }
        List<String> result = new ArrayList<>(List.of(normalized.split("\n", -1)));
        if (result.get(result.size() - 1).isEmpty()) {
            result.remove(result.size() - 1);
        }
        return result;
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static String readIfExists(Path file) {
        if (!Files.isRegularFile(file)) {
            return "";
        }
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new DeployException("读取 .env 失败: " + file, e);
        }
    }

    public record EnvFile(Path path, String maskedContent) {
    }
}
