package com.local.cicd.exec;

import java.util.List;
import java.util.Locale;

/**
 * 唯一允许出现 shell 包装的地方：用户在项目设置里显式填写的自定义构建命令。
 * 内置命令一律走 argv，不经过这里。
 */
public final class ShellCommand {

    private ShellCommand() {
    }

    public static List<String> argv(String commandLine) {
        if (commandLine == null || commandLine.isBlank()) {
            throw new IllegalArgumentException("自定义命令不能为空");
        }
        String command = commandLine.trim();
        boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
        return windows
            ? List.of("cmd.exe", "/c", command)
            : List.of("sh", "-c", command);
    }
}
