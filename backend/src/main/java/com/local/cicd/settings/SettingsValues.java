package com.local.cicd.settings;

/** HTTP 层的可空视图：null 一律表示"用下一层的约定"。 */
public record SettingsValues(Integer maxConcurrentBuilds, Integer logRetentionDays,
                             Integer workspaceRetention, String serverBaseUrl,
                             String tagTimezone) {

    public static SettingsValues empty() {
        return new SettingsValues(null, null, null, null, null);
    }

    public static SettingsValues from(SettingsRow row) {
        return new SettingsValues(row.getMaxConcurrentBuilds(), row.getLogRetentionDays(),
            row.getWorkspaceRetention(), row.getServerBaseUrl(), row.getTagTimezone());
    }
}
