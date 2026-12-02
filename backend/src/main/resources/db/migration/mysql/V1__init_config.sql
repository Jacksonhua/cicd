CREATE TABLE git_credential (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    name        VARCHAR(100) NOT NULL,
    type        VARCHAR(20)  NOT NULL,
    username    VARCHAR(200) NULL,
    secret_enc  VARCHAR(2000) NOT NULL,
    created_at  DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_git_credential_name (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE registry (
    id          BIGINT        NOT NULL AUTO_INCREMENT,
    name        VARCHAR(100)  NOT NULL,
    host        VARCHAR(300)  NOT NULL,
    namespace   VARCHAR(200)  NULL,
    username    VARCHAR(200)  NOT NULL,
    password_enc VARCHAR(2000) NOT NULL,
    created_at  DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_registry_name (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE project (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    name              VARCHAR(100) NOT NULL,
    slug              VARCHAR(64)  NOT NULL,
    repo_url          VARCHAR(500) NOT NULL,
    git_credential_id BIGINT       NULL,
    default_branch    VARCHAR(200) NULL,
    module_path       VARCHAR(200) NULL,
    build_command     VARCHAR(1000) NULL,
    jar_glob          VARCHAR(200) NULL,
    tag_push_enabled  BIT(1)       NULL,
    registry_id       BIGINT       NULL,
    image_name        VARCHAR(200) NULL,
    dockerfile_mode   VARCHAR(20)  NULL,
    dockerfile_content TEXT        NULL,
    dockerfile_path   VARCHAR(300) NULL,
    compose_mode      VARCHAR(20)  NULL,
    compose_content   TEXT         NULL,
    compose_path      VARCHAR(300) NULL,
    deploy_enabled    BIT(1)       NULL,
    env_name          VARCHAR(50)  NULL,
    created_at        DATETIME(6)  NOT NULL,
    updated_at        DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_project_slug (slug),
    KEY idx_project_credential (git_credential_id),
    KEY idx_project_registry (registry_id),
    CONSTRAINT fk_project_credential FOREIGN KEY (git_credential_id) REFERENCES git_credential (id),
    CONSTRAINT fk_project_registry FOREIGN KEY (registry_id) REFERENCES registry (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE project_variable (
    id        BIGINT       NOT NULL AUTO_INCREMENT,
    project_id BIGINT      NOT NULL,
    var_key   VARCHAR(200) NOT NULL,
    value_enc VARCHAR(4000) NOT NULL,
    is_secret BIT(1)       NOT NULL,
    remark    VARCHAR(500) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_variable_project_key (project_id, var_key),
    CONSTRAINT fk_variable_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE config_output (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    project_id  BIGINT       NOT NULL,
    name        VARCHAR(100) NOT NULL,
    format      VARCHAR(20)  NOT NULL,
    anchor      VARCHAR(20)  NOT NULL,
    target_path VARCHAR(300) NOT NULL,
    template    TEXT         NULL,
    enabled     BIT(1)       NOT NULL,
    sort_order  INT          NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_config_output_project_name (project_id, name),
    CONSTRAINT fk_config_output_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE tag_sequence (
    project_id  BIGINT       NOT NULL,
    pom_version VARCHAR(100) NOT NULL,
    seq_day     CHAR(6)      NOT NULL,
    last_seq    INT          NOT NULL,
    PRIMARY KEY (project_id, pom_version, seq_day),
    CONSTRAINT fk_tag_sequence_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
