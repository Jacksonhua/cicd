package com.local.cicd.pipeline.stage;

import com.local.cicd.pipeline.StageException;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

@Component
public class JarResolver {

    private static final List<String> EXCLUDED_SUFFIXES =
        List.of("-sources.jar", "-javadoc.jar", ".original");
    private static final int MAX_DEPTH = 6;

    public String resolve(Path workspace, String modulePath, String glob) {
        Path base = modulePath == null || modulePath.isBlank()
            ? workspace
            : workspace.resolve(modulePath).normalize();
        if (!Files.isDirectory(base)) {
            throw new StageException("模块目录不存在: " + base);
        }
        PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + glob);
        List<String> matches = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(base, MAX_DEPTH)) {
            stream.filter(Files::isRegularFile)
                .filter(path -> !excluded(path))
                .filter(path -> matcher.matches(base.relativize(path)))
                .forEach(path -> matches.add(toUnixPath(workspace.relativize(path))));
        } catch (IOException e) {
            throw new StageException("扫描构建产物失败: " + base, e);
        }

        if (matches.isEmpty()) {
            throw new StageException("构建未产出 jar：在 " + base + " 未匹配到 " + glob);
        }
        if (matches.size() > 1) {
            throw new StageException("匹配到多个 jar，无法确定产物："
                + System.lineSeparator() + "- " + String.join(System.lineSeparator() + "- ", matches)
                + System.lineSeparator() + "请配置 jar_glob 或 module_path");
        }
        return matches.get(0);
    }

    private static boolean excluded(Path path) {
        String name = path.getFileName().toString();
        return EXCLUDED_SUFFIXES.stream().anyMatch(name::endsWith);
    }

    private static String toUnixPath(Path path) {
        return path.toString().replace('\\', '/');
    }
}
