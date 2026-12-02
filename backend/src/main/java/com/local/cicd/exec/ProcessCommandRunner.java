package com.local.cicd.exec;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class ProcessCommandRunner implements CommandRunner {

    private static final Set<String> ENV_ALLOWLIST = Set.of(
        "PATH", "PATHEXT", "SystemRoot", "windir", "SystemDrive",
        "TEMP", "TMP", "HOME", "USERPROFILE",
        "JAVA_HOME", "MAVEN_OPTS",
        "DOCKER_HOST", "DOCKER_CONFIG", "LANG", "LC_ALL");

    private static final int MAX_CAPTURE_CHARS = 256 * 1024;
    private static final Duration GRACEFUL_KILL_WAIT = Duration.ofSeconds(5);

    @Override
    public CommandResult run(CommandSpec spec, OutputSink sink) {
        Instant start = Instant.now();
        StringBuilder captured = new StringBuilder();

        ProcessBuilder builder = new ProcessBuilder(spec.argv());
        builder.directory(spec.workDir().toFile());
        builder.redirectErrorStream(true);
        builder.environment().clear();
        Map<String, String> parent = System.getenv();
        for (String key : ENV_ALLOWLIST) {
            String value = parent.get(key);
            if (value != null) {
                builder.environment().put(key, value);
            }
        }
        builder.environment().putAll(spec.env());
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");

        try {
            Process process = builder.start();

            Thread reader = new Thread(() -> pump(process, sink, captured),
                "cmd-output-" + process.pid());
            reader.setDaemon(true);
            reader.start();

            boolean finished = process.waitFor(spec.timeout().toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
            boolean timedOut = false;
            if (!finished) {
                timedOut = true;
                killTree(process);
            }
            process.waitFor();
            reader.join(GRACEFUL_KILL_WAIT.toMillis());

            String output = captured.length() > MAX_CAPTURE_CHARS
                ? captured.substring(0, MAX_CAPTURE_CHARS) + "\n…(truncated)"
                : captured.toString();

            return new CommandResult(process.exitValue(), timedOut,
                Duration.between(start, Instant.now()), output);
        } catch (Exception e) {
            throw new CommandExecutionException("命令启动失败: " + String.join(" ", spec.argv()), e);
        }
    }

    private static void pump(Process process, OutputSink sink, StringBuilder captured) {
        try (BufferedReader reader = new BufferedReader(
            new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            StringBuilder line = new StringBuilder();
            int ch;
            while ((ch = reader.read()) != -1) {
                if (ch == '\n' || ch == '\r') {
                    flushLine(line, sink, captured);
                } else {
                    line.append((char) ch);
                }
            }
            flushLine(line, sink, captured);
        } catch (Exception ignored) {
            // 进程被杀时管道会提前关闭，属于预期
        }
    }

    private static void flushLine(StringBuilder line, OutputSink sink, StringBuilder captured) {
        if (line.length() == 0) {
            return;
        }
        String text = line.toString();
        line.setLength(0);
        if (captured.length() < MAX_CAPTURE_CHARS) {
            captured.append(text).append('\n');
        }
        sink.accept(text);
    }

    private static void killTree(Process process) {
        process.descendants().forEach(ProcessHandle::destroy);
        process.destroy();
        try {
            if (!process.waitFor(GRACEFUL_KILL_WAIT.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
    }
}
