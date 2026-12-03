CREATE TABLE build (
    id             BIGINT        NOT NULL AUTO_INCREMENT,
    project_id     BIGINT        NOT NULL,
    build_no       INT           NOT NULL,
    status         VARCHAR(20)   NOT NULL,
    trigger_type   VARCHAR(20)   NOT NULL,
    trigger_by     VARCHAR(200)  NULL,
    branch         VARCHAR(200)  NULL,
    commit_sha     VARCHAR(64)   NULL,
    commit_message VARCHAR(1000) NULL,
    pom_version    VARCHAR(100)  NULL,
    tag_name       VARCHAR(200)  NULL,
    image_ref      VARCHAR(500)  NULL,
    artifact_path  VARCHAR(500)  NULL,
    current_stage  VARCHAR(20)   NULL,
    error_stage    VARCHAR(20)   NULL,
    error_message  VARCHAR(4000) NULL,
    log_path       VARCHAR(500)  NULL,
    started_at     DATETIME(6)   NULL,
    finished_at    DATETIME(6)   NULL,
    duration_ms    BIGINT        NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_build_project_no (project_id, build_no),
    UNIQUE KEY uk_build_project_tag (project_id, tag_name),
    KEY idx_build_status (status),
    KEY idx_build_project_id (project_id, id),
    CONSTRAINT fk_build_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE build_stage (
    id          BIGINT        NOT NULL AUTO_INCREMENT,
    build_id    BIGINT        NOT NULL,
    stage       VARCHAR(20)   NOT NULL,
    status      VARCHAR(20)   NOT NULL,
    exit_code   INT           NULL,
    message     VARCHAR(4000) NULL,
    started_at  DATETIME(6)   NULL,
    finished_at DATETIME(6)   NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_build_stage (build_id, stage),
    CONSTRAINT fk_build_stage_build FOREIGN KEY (build_id) REFERENCES build (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE deploy_record (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    project_id       BIGINT        NOT NULL,
    build_id         BIGINT        NULL,
    image_ref        VARCHAR(500)  NULL,
    status           VARCHAR(20)   NULL,
    message          VARCHAR(4000) NULL,
    config_snapshot  TEXT          NULL,
    compose_snapshot TEXT          NULL,
    created_at       DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    KEY idx_deploy_project_created (project_id, created_at),
    CONSTRAINT fk_deploy_record_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT fk_deploy_record_build FOREIGN KEY (build_id) REFERENCES build (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE webhook_delivery (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    project_id  BIGINT       NOT NULL,
    delivery_id VARCHAR(200) NOT NULL,
    received_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_webhook_delivery (project_id, delivery_id),
    CONSTRAINT fk_webhook_delivery_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
