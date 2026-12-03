CREATE TABLE build (
    id             BIGINT        AUTO_INCREMENT PRIMARY KEY,
    project_id     BIGINT        NOT NULL,
    build_no       INT           NOT NULL,
    status         VARCHAR(20)   NOT NULL,
    trigger_type   VARCHAR(20)   NOT NULL,
    trigger_by     VARCHAR(200),
    branch         VARCHAR(200),
    commit_sha     VARCHAR(64),
    commit_message VARCHAR(1000),
    pom_version    VARCHAR(100),
    tag_name       VARCHAR(200),
    image_ref      VARCHAR(500),
    artifact_path  VARCHAR(500),
    current_stage  VARCHAR(20),
    error_stage    VARCHAR(20),
    error_message  VARCHAR(4000),
    log_path       VARCHAR(500),
    started_at     TIMESTAMP(6),
    finished_at    TIMESTAMP(6),
    duration_ms    BIGINT,
    CONSTRAINT uk_build_project_no UNIQUE (project_id, build_no),
    CONSTRAINT uk_build_project_tag UNIQUE (project_id, tag_name),
    CONSTRAINT fk_build_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE
);

CREATE INDEX idx_build_status ON build (status);
CREATE INDEX idx_build_project_id ON build (project_id, id);

CREATE TABLE build_stage (
    id          BIGINT        AUTO_INCREMENT PRIMARY KEY,
    build_id    BIGINT        NOT NULL,
    stage       VARCHAR(20)   NOT NULL,
    status      VARCHAR(20)   NOT NULL,
    exit_code   INT,
    message     VARCHAR(4000),
    started_at  TIMESTAMP(6),
    finished_at TIMESTAMP(6),
    CONSTRAINT uk_build_stage UNIQUE (build_id, stage),
    CONSTRAINT fk_build_stage_build FOREIGN KEY (build_id) REFERENCES build (id) ON DELETE CASCADE
);

CREATE TABLE deploy_record (
    id               BIGINT        AUTO_INCREMENT PRIMARY KEY,
    project_id       BIGINT        NOT NULL,
    build_id         BIGINT,
    image_ref        VARCHAR(500),
    status           VARCHAR(20),
    message          VARCHAR(4000),
    config_snapshot  TEXT,
    compose_snapshot TEXT,
    created_at       TIMESTAMP(6)  NOT NULL,
    CONSTRAINT fk_deploy_record_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT fk_deploy_record_build FOREIGN KEY (build_id) REFERENCES build (id) ON DELETE SET NULL
);

CREATE INDEX idx_deploy_project_created ON deploy_record (project_id, created_at);

CREATE TABLE webhook_delivery (
    id          BIGINT       AUTO_INCREMENT PRIMARY KEY,
    project_id  BIGINT       NOT NULL,
    delivery_id VARCHAR(200) NOT NULL,
    received_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT uk_webhook_delivery UNIQUE (project_id, delivery_id),
    CONSTRAINT fk_webhook_delivery_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE
);
