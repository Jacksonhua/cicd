package com.local.cicd.exec;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public record CommandSpec(List<String> argv, Path workDir, Map<String, String> env,
                          Duration timeout) {

    private static final Pattern URL_USERINFO =
        Pattern.compile("([A-Za-z][A-Za-z0-9+.\\-]*://)[^/@\\s]+@");

    private static final List<String> SENSITIVE_KEY_FRAGMENTS = List.of(
        "http.extraheader", "token", "password", "secret");

    public CommandSpec {
        if (argv == null || argv.isEmpty()) {
            throw new IllegalArgumentException("argv 不能为空");
        }
        if (workDir == null) {
            throw new IllegalArgumentException("workDir 不能为空");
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
        Map<String, String> merged = new HashMap<>(env);
        if (extra != null) {
            merged.putAll(extra);
        }
        return new CommandSpec(argv, workDir, merged, timeout);
    }

    /**
     * 用于日志/异常的命令描述，敏感参数会被打码：
     * {@code --password} 的后一个参数、敏感键的 {@code =} 值、URL 中的 userinfo。
     */
    public String describe() {
        List<String> parts = new ArrayList<>(argv.size());
        boolean maskNext = false;
        for (String arg : argv) {
            if (maskNext) {
                parts.add("***");
                maskNext = false;
                continue;
            }
            if (arg.equalsIgnoreCase("--password")) {
                parts.add(arg);
                maskNext = true;
                continue;
            }
            String masked = arg;
            int equals = masked.indexOf('=');
            if (equals > 0 && isSensitiveKey(masked.substring(0, equals))) {
                masked = masked.substring(0, equals) + "=***";
            }
            masked = URL_USERINFO.matcher(masked).replaceAll("$1***@");
            parts.add(masked);
        }
        return String.join(" ", parts);
    }

    private static boolean isSensitiveKey(String key) {
        String lower = key.toLowerCase(Locale.ROOT);
        for (String fragment : SENSITIVE_KEY_FRAGMENTS) {
            if (lower.contains(fragment)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String toString() {
        // record 默认 toString 会打印 argv 与 env 的值；只暴露脱敏后的命令和 env 键名
        return describe() + " env=" + env.keySet().stream().sorted().toList();
    }
}
