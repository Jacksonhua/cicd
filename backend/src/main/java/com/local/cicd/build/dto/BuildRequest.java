package com.local.cicd.build.dto;

public record BuildRequest(String branch, String commit, Boolean tagPush) {

    public static BuildRequest empty() {
        return new BuildRequest(null, null, null);
    }
}
