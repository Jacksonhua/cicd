CREATE TABLE settings (
    id                    INT          NOT NULL,
    max_concurrent_builds INT,
    log_retention_days    INT,
    workspace_retention   INT,
    server_base_url       VARCHAR(300),
    tag_timezone          VARCHAR(64),
    updated_at            TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT ck_settings_singleton CHECK (id = 1)
);
