package com.local.cicd.exec;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

public record CommandSpec(List<String> argv, Path workDir, Map<String, String> env,
                          Duration timeout) {

    public CommandSpec {
        if (argv == null || argv.isEmpty()) {
            throw new IllegalArgumentException("argv 不能为空");
        }
        argv = List.copyOf(argv);
        env = env == null ? Map.of() : Map.copyOf(env);
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout 必须为正数");
        }
    }

    public static CommandSpec of(Path workDir, String... argv) {
        return new CommandSpec(List.of(argv), workDir, Map.of(), Duration.ofMinutes(10));
    }

    public CommandSpec withTimeout(Duration value) {
        return new CommandSpec(argv, workDir, env, value);
    }

    public CommandSpec withEnv(Map<String, String> extra) {
        java.util.Map<String, String> merged = new java.util.HashMap<>(env);
        merged.putAll(extra);
        return new CommandSpec(argv, workDir, merged, timeout);
    }
}
