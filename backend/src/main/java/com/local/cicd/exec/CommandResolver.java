package com.local.cicd.exec;

import org.springframework.stereotype.Component;

@Component
public class CommandResolver {

    private final ToolProperties tools;

    public CommandResolver(ToolProperties tools) {
        this.tools = tools;
    }

    public String git() {
        return pick(tools.git(), "git");
    }

    public String mvn() {
        return pick(tools.mvn(), isWindows() ? "mvn.cmd" : "mvn");
    }

    public String docker() {
        return pick(tools.docker(), "docker");
    }

    private static String pick(String configured, String fallback) {
        return configured == null || configured.isBlank() ? fallback : configured.trim();
    }

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase().contains("win");
    }
}
