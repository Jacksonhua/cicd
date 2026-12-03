package com.local.cicd.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;

/**
 * 假 docker 可执行文件。本机没有 Docker，所有 docker 交互都必须指向它。
 *
 * <p>每次调用在 docker-argv.log 里追加两行：第一行是工作目录，第二行是参数原文。
 */
public final class ComposeDockerStub {

    private static final boolean WINDOWS =
        System.getProperty("os.name").toLowerCase().contains("win");

    private final Path script;
    private final Path argvLog;

    private ComposeDockerStub(Path script, Path argvLog) {
        this.script = script;
        this.argvLog = argvLog;
    }

    public static ComposeDockerStub create(Path dir, int exitCode, List<String> stdout) {
        try {
            Files.createDirectories(dir);
            Path argvLog = dir.resolve("docker-argv.log").toAbsolutePath();
            Files.deleteIfExists(argvLog);
            Path script = dir.resolve(WINDOWS ? "docker.cmd" : "docker.sh");
            String body = WINDOWS
                ? windowsScript(argvLog, exitCode, stdout)
                : posixScript(argvLog, exitCode, stdout);
            Files.writeString(script, body, StandardCharsets.UTF_8);
            if (!WINDOWS) {
                Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
            }
            return new ComposeDockerStub(script, argvLog);
        } catch (IOException e) {
            throw new IllegalStateException("无法生成 docker stub", e);
        }
    }

    public static ComposeDockerStub ok(Path dir, String... stdout) {
        return create(dir, 0, List.of(stdout));
    }

    public String executable() {
        return script.toAbsolutePath().toString();
    }

    public Path argvLog() {
        return argvLog;
    }

    public List<Invocation> calls() {
        if (!Files.exists(argvLog)) {
            return List.of();
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(argvLog, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取 stub 调用记录失败: " + argvLog, e);
        }
        if (lines.size() % 2 != 0) {
            throw new IllegalStateException("stub 调用记录行数为奇数: " + lines);
        }
        List<Invocation> calls = new ArrayList<>();
        for (int i = 0; i < lines.size(); i += 2) {
            calls.add(new Invocation(lines.get(i).trim(), lines.get(i + 1).trim()));
        }
        return calls;
    }

    public List<String> args() {
        return calls().stream().map(Invocation::args).toList();
    }

    private static String windowsScript(Path log, int exitCode, List<String> stdout) {
        StringBuilder sb = new StringBuilder("@echo off\r\n");
        sb.append("echo %CD%>>\"").append(log).append("\"\r\n");
        sb.append("echo %*>>\"").append(log).append("\"\r\n");
        for (String line : stdout) {
            sb.append("echo ").append(line).append("\r\n");
        }
        sb.append("exit /b ").append(exitCode).append("\r\n");
        return sb.toString();
    }

    private static String posixScript(Path log, int exitCode, List<String> stdout) {
        String quoted = "'" + log.toString().replace("'", "'\\''") + "'";
        StringBuilder sb = new StringBuilder("#!/bin/sh\n");
        sb.append("pwd >> ").append(quoted).append('\n');
        sb.append("printf '%s\\n' \"$*\" >> ").append(quoted).append('\n');
        for (String line : stdout) {
            sb.append("printf '%s\\n' '")
                .append(line.replace("'", "'\\''"))
                .append("'\n");
        }
        sb.append("exit ").append(exitCode).append('\n');
        return sb.toString();
    }

    public record Invocation(String workDir, String args) {
    }
}
