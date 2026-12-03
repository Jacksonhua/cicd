package com.local.cicd.settings;

/** 运行期唯一读取口：所有字段已合成。serverBaseUrl 未配置时为空串。 */
public record EffectiveSettings(int maxConcurrentBuilds, int logRetentionDays,
                                int workspaceRetention, String serverBaseUrl,
                                String tagTimezone) {
}
