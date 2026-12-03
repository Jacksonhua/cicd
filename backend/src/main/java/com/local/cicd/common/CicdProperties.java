package com.local.cicd.common;

import com.local.cicd.exec.ToolProperties;
import java.time.DateTimeException;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "cicd")
public record CicdProperties(
    String home,
    String secretKey,
    String tagTimezone,
    Integer maxConcurrentBuilds,
    Integer logRetentionDays,
    Integer workspaceRetention,
    String serverBaseUrl,
    ToolProperties tools
) {

    public static final String DEFAULT_HOME = "./data";
    public static final String DEFAULT_TAG_TIMEZONE = "Asia/Shanghai";
    public static final int DEFAULT_MAX_CONCURRENT_BUILDS = 2;
    public static final int DEFAULT_LOG_RETENTION_DAYS = 30;
    public static final int DEFAULT_WORKSPACE_RETENTION = 5;

    public CicdProperties {
        home = blankToDefault(home, DEFAULT_HOME);
        secretKey = secretKey == null ? "" : secretKey.trim();
        tagTimezone = blankToDefault(tagTimezone, DEFAULT_TAG_TIMEZONE);
        maxConcurrentBuilds = positiveOr(maxConcurrentBuilds, DEFAULT_MAX_CONCURRENT_BUILDS);
        logRetentionDays = positiveOr(logRetentionDays, DEFAULT_LOG_RETENTION_DAYS);
        workspaceRetention = nonNegativeOr(workspaceRetention, DEFAULT_WORKSPACE_RETENTION);
        serverBaseUrl = serverBaseUrl == null ? "" : serverBaseUrl.trim();
        tools = tools == null ? new ToolProperties(null, null, null) : tools;
    }

    public ZoneId tagZone() {
        try {
            return ZoneId.of(tagTimezone);
        } catch (DateTimeException e) {
            throw new IllegalStateException("CICD_TAG_TIMEZONE 不是合法时区: " + tagTimezone, e);
        }
    }

    public int maxConcurrentBuildsOrDefault() {
        return maxConcurrentBuilds;
    }

    public int logRetentionDaysOrDefault() {
        return logRetentionDays;
    }

    public int workspaceRetentionOrDefault() {
        return workspaceRetention;
    }

    private static String blankToDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static int positiveOr(Integer value, int fallback) {
        return value == null || value <= 0 ? fallback : value;
    }

    private static int nonNegativeOr(Integer value, int fallback) {
        return value == null || value < 0 ? fallback : value;
    }
}
