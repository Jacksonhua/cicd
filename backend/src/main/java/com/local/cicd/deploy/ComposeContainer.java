package com.local.cicd.deploy;

public record ComposeContainer(String name, String service, String state, Integer exitCode) {

    public boolean running() {
        return "running".equalsIgnoreCase(state);
    }

    public String describe() {
        String suffix = exitCode == null ? "" : ", exit=" + exitCode;
        return name + "(" + state + suffix + ")";
    }
}
