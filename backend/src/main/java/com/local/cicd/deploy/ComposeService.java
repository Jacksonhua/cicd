package com.local.cicd.deploy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandRunner;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.exec.OutputSink;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * docker compose 的唯一出口。所有命令都是 argv 数组，工作目录固定为部署目录。
 */
@Component
public class ComposeService {

    static final Duration CONFIG_TIMEOUT = Duration.ofMinutes(2);
    static final Duration UP_TIMEOUT = Duration.ofMinutes(10);
    static final Duration PS_TIMEOUT = Duration.ofSeconds(60);

    private final CommandRunner runner;
    private final CommandResolver resolver;
    private final ObjectMapper json;

    public ComposeService(CommandRunner runner, CommandResolver resolver, ObjectMapper json) {
        this.runner = runner;
        this.resolver = resolver;
        this.json = json;
    }

    /** docker compose -p {slug} config -q */
    public CommandResult validate(Path deployDir, String slug, OutputSink sink) {
        return run(deployDir, slug, List.of("config", "-q"), CONFIG_TIMEOUT, sink);
    }

    /** docker compose -p {slug} up -d --remove-orphans */
    public CommandResult up(Path deployDir, String slug, OutputSink sink) {
        return run(deployDir, slug, List.of("up", "-d", "--remove-orphans"), UP_TIMEOUT, sink);
    }

    /** docker compose -p {slug} ps --format json */
    public List<ComposeContainer> ps(Path deployDir, String slug, OutputSink sink) {
        CommandResult result = run(deployDir, slug,
            List.of("ps", "--format", "json"), PS_TIMEOUT, sink);
        if (!result.success()) {
            throw new DeployException("docker compose ps 失败 (exit=" + result.exitCode() + "): "
                + tail(result.output(), 800));
        }
        return parse(result.output(), sink);
    }

    private CommandResult run(Path deployDir, String slug, List<String> args,
                              Duration timeout, OutputSink sink) {
        List<String> argv = new ArrayList<>();
        argv.add(resolver.docker());
        argv.add("compose");
        argv.add("-p");
        argv.add(ComposeNames.projectName(slug));
        argv.addAll(args);
        return runner.run(new CommandSpec(argv, deployDir, Map.of(), timeout), sink);
    }

    private List<ComposeContainer> parse(String output, OutputSink sink) {
        List<ComposeContainer> containers = new ArrayList<>();
        if (output == null || output.isBlank()) {
            return containers;
        }
        for (String raw : output.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            try {
                JsonNode node = json.readTree(line);
                containers.add(new ComposeContainer(
                    text(node, "Name"),
                    text(node, "Service"),
                    text(node, "State"),
                    node.hasNonNull("ExitCode") ? node.get("ExitCode").asInt() : null));
            } catch (Exception e) {
                sink.accept("跳过无法解析的 compose ps 输出: " + line);
            }
        }
        return containers;
    }

    private static String text(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.get(field).asText() : "";
    }

    public static String tail(String output, int maxChars) {
        if (output == null) {
            return "";
        }
        String trimmed = output.strip();
        return trimmed.length() <= maxChars
            ? trimmed
            : trimmed.substring(trimmed.length() - maxChars);
    }
}
