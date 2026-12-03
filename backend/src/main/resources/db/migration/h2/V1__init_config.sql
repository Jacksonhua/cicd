CREATE TABLE git_credential (
    id          BIGINT        AUTO_INCREMENT PRIMARY KEY,
    name        VARCHAR(100)  NOT NULL,
    type        VARCHAR(20)   NOT NULL,
    username    VARCHAR(200),
    secret_enc  TEXT          NOT NULL,
    created_at  TIMESTAMP(6)  NOT NULL,
    CONSTRAINT uk_git_credential_name UNIQUE (name)
);

CREATE TABLE registry (
    id           BIGINT        AUTO_INCREMENT PRIMARY KEY,
    name         VARCHAR(100)  NOT NULL,
    host         VARCHAR(300)  NOT NULL,
    namespace    VARCHAR(200),
    username     VARCHAR(200)  NOT NULL,
    password_enc VARCHAR(2000) NOT NULL,
    created_at   TIMESTAMP(6)  NOT NULL,
    CONSTRAINT uk_registry_name UNIQUE (name)
);

CREATE TABLE project (
    id                 BIGINT        AUTO_INCREMENT PRIMARY KEY,
    name               VARCHAR(100)  NOT NULL,
    slug               VARCHAR(64)   NOT NULL,
    repo_url           VARCHAR(500)  NOT NULL,
    git_credential_id  BIGINT,
    default_branch     VARCHAR(200),
    module_path        VARCHAR(200),
    build_command      VARCHAR(1000),
    jar_glob           VARCHAR(200),
    tag_push_enabled   BOOLEAN,
    registry_id        BIGINT,
    image_name         VARCHAR(200),
    dockerfile_mode    VARCHAR(20),
    dockerfile_content TEXT,
    dockerfile_path    VARCHAR(300),
    compose_mode       VARCHAR(20),
    compose_content    TEXT,
    compose_path       VARCHAR(300),
    deploy_enabled     BOOLEAN,
    env_name           VARCHAR(50),
    created_at         TIMESTAMP(6)  NOT NULL,
    updated_at         TIMESTAMP(6)  NOT NULL,
    CONSTRAINT uk_project_slug UNIQUE (slug),
    CONSTRAINT fk_project_credential FOREIGN KEY (git_credential_id) REFERENCES git_credential (id),
    CONSTRAINT fk_project_registry FOREIGN KEY (registry_id) REFERENCES registry (id)
);

CREATE INDEX idx_project_credential ON project (git_credential_id);
CREATE INDEX idx_project_registry ON project (registry_id);

CREATE TABLE project_variable (
    id         BIGINT        AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT        NOT NULL,
    var_key    VARCHAR(200)  NOT NULL,
    value_enc  VARCHAR(4000) NOT NULL,
    is_secret  BOOLEAN       NOT NULL,
    remark     VARCHAR(500),
    CONSTRAINT uk_variable_project_key UNIQUE (project_id, var_key),
    CONSTRAINT fk_variable_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE
);

CREATE TABLE config_output (
    id          BIGINT       AUTO_INCREMENT PRIMARY KEY,
    project_id  BIGINT       NOT NULL,
    name        VARCHAR(100) NOT NULL,
    format      VARCHAR(20)  NOT NULL,
    anchor      VARCHAR(20)  NOT NULL,
    target_path VARCHAR(300) NOT NULL,
    template    TEXT,
    enabled     BOOLEAN      NOT NULL,
    sort_order  INT          NOT NULL,
    CONSTRAINT uk_config_output_project_name UNIQUE (project_id, name),
    CONSTRAINT fk_config_output_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE
);

CREATE TABLE tag_sequence (
    project_id  BIGINT       NOT NULL,
    pom_version VARCHAR(100) NOT NULL,
    seq_day     VARCHAR(6)   NOT NULL,
    last_seq    INT          NOT NULL,
    PRIMARY KEY (project_id, pom_version, seq_day),
    CONSTRAINT fk_tag_sequence_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE
);
