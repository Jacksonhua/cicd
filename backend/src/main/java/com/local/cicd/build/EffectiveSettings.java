package com.local.cicd.build;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

public record EffectiveSettings(
    String slug,
    String branch,
    String buildCommand,
    String jarGlob,
    String modulePath,
    String dockerfilePath,
    String composeFileName,
    String imageRepo,
    boolean tagPushEnabled,
    boolean deployEnabled,
    String envName,
    ZoneId tagZone,
    Path home,
    int maxConcurrentBuilds,
    int logRetentionDays,
    int workspaceRetention
) {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyMMdd");

    public Path workspace(long buildNo) {
        return home.resolve("workspaces").resolve(slug).resolve(Long.toString(buildNo));
    }

    public Path deployDir() {
        return home.resolve("deploy").resolve(slug);
    }

    public Path mirrorDir() {
        return home.resolve("repos").resolve(slug + ".git");
    }

    public Path logFile(long buildNo) {
        return home.resolve("logs").resolve(slug).resolve(buildNo + ".log");
    }

    public LocalDate today() {
        return LocalDate.now(tagZone);
    }

    public String day() {
        return DAY.format(today());
    }
}
