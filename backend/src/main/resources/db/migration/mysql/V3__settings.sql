CREATE TABLE settings (
    id                    INT          NOT NULL,
    max_concurrent_builds INT          NULL,
    log_retention_days    INT          NULL,
    workspace_retention   INT          NULL,
    server_base_url       VARCHAR(300) NULL,
    tag_timezone          VARCHAR(64)  NULL,
    updated_at            DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT ck_settings_singleton CHECK (id = 1)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
