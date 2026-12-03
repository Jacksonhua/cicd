package com.local.cicd.settings;

import com.local.cicd.common.ApiException;
import com.local.cicd.common.CicdProperties;
import com.local.cicd.settings.dto.SettingsRequest;
import com.local.cicd.settings.dto.SettingsResponse;
import java.net.URI;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SettingsService {

    static final int ID = 1;

    static final int FALLBACK_MAX_CONCURRENT = 2;
    static final int FALLBACK_LOG_RETENTION_DAYS = 30;
    static final int FALLBACK_WORKSPACE_RETENTION = 5;
    static final String FALLBACK_TAG_TIMEZONE = "Asia/Shanghai";

    private final SettingsRepository repository;
    private final CicdProperties properties;

    public SettingsService(SettingsRepository repository, CicdProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public SettingsResponse view() {
        SettingsValues stored = stored();
        return new SettingsResponse(home(), stored, defaults(), effectiveOf(stored));
    }

    /** 运行期读取口。单行表，一次主键查询，不做缓存（改完立刻生效比省一次查询重要）。 */
    @Transactional(readOnly = true)
    public EffectiveSettings effective() {
        return effectiveOf(stored());
    }

    @Transactional
    public SettingsResponse update(SettingsRequest request) {
        validate(request);
        SettingsRow row = repository.findById(ID).orElseGet(SettingsRow::new);
        row.setId(ID);
        row.setMaxConcurrentBuilds(request.maxConcurrentBuilds());
        row.setLogRetentionDays(request.logRetentionDays());
        row.setWorkspaceRetention(request.workspaceRetention());
        row.setServerBaseUrl(normalizeBaseUrl(request.serverBaseUrl()));
        row.setTagTimezone(trimToNull(request.tagTimezone()));
        row.setUpdatedAt(LocalDateTime.now());
        repository.save(row);
        return view();
    }

    private SettingsValues stored() {
        return repository.findById(ID).map(SettingsValues::from).orElseGet(SettingsValues::empty);
    }

    private SettingsValues defaults() {
        return new SettingsValues(
            orDefault(properties.maxConcurrentBuilds(), FALLBACK_MAX_CONCURRENT),
            orDefault(properties.logRetentionDays(), FALLBACK_LOG_RETENTION_DAYS),
            orDefault(properties.workspaceRetention(), FALLBACK_WORKSPACE_RETENTION),
            // serverBaseUrl 允许为空串（未配置）：此时 webhook 地址回落成相对路径
            orDefault(properties.serverBaseUrl(), ""),
            orDefault(properties.tagTimezone(), FALLBACK_TAG_TIMEZONE));
    }

    private EffectiveSettings effectiveOf(SettingsValues stored) {
        SettingsValues fallback = defaults();
        return new EffectiveSettings(
            pick(stored.maxConcurrentBuilds(), fallback.maxConcurrentBuilds()),
            pick(stored.logRetentionDays(), fallback.logRetentionDays()),
            pick(stored.workspaceRetention(), fallback.workspaceRetention()),
            pick(stored.serverBaseUrl(), fallback.serverBaseUrl()),
            pick(stored.tagTimezone(), fallback.tagTimezone()));
    }

    private void validate(SettingsRequest request) {
        if (request.serverBaseUrl() != null && !request.serverBaseUrl().isBlank()) {
            String normalized = normalizeBaseUrl(request.serverBaseUrl());
            try {
                URI uri = URI.create(normalized);
                String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
                if (!scheme.equals("http") && !scheme.equals("https")) {
                    throw new IllegalArgumentException("scheme");
                }
                if (uri.getHost() == null) {
                    throw new IllegalArgumentException("host");
                }
                if (uri.getPath() != null && !uri.getPath().isEmpty() && !uri.getPath().equals("/")) {
                    throw new IllegalArgumentException("path");
                }
                if (uri.getQuery() != null) {
                    throw new IllegalArgumentException("query");
                }
            } catch (IllegalArgumentException e) {
                throw ApiException.badRequest("VALIDATION_FAILED",
                    "serverBaseUrl 必须是不带路径的 http(s) 地址，例如 https://ci.example.com");
            }
        }
        if (request.tagTimezone() != null && !request.tagTimezone().isBlank()) {
            try {
                ZoneId.of(request.tagTimezone().trim());
            } catch (java.time.DateTimeException e) {
                throw ApiException.badRequest("VALIDATION_FAILED",
                    "tagTimezone 不是合法时区: " + request.tagTimezone());
            }
        }
    }

    private static String normalizeBaseUrl(String value) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            return null;
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Integer orDefault(Integer value, int fallback) {
        return value == null ? fallback : value;
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static int pick(Integer stored, Integer fallback) {
        return stored != null ? stored : fallback;
    }

    private static String pick(String stored, String fallback) {
        return stored != null && !stored.isBlank() ? stored : fallback;
    }

    private String home() {
        return Path.of(properties.home()).toAbsolutePath().normalize().toString();
    }
}
