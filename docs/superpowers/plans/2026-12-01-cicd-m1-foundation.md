# M1 骨架与配置域 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 建成可启动的 Spring Boot 后端骨架，提供项目/变量/配置输出/凭证/镜像仓库的 CRUD，以及「约定解析 + 配置渲染 + 解析预览」接口，全部有自动化测试。

**Architecture:** 单 Spring Boot 应用，按领域包划分。配置域与执行域彻底分离：本阶段只做"配置进、渲染出"，不碰 git/mvn/docker。可空字段一律表示「用约定」，由 `ProjectSettingsResolver` 在运行时合成唯一一份解析结果，预览与后续执行共用。

**Tech Stack:** Java 17、Spring Boot 3.3.x、Spring Data JPA、Flyway、Lombok、JUnit 5 + AssertJ + MockMvc + SnakeYAML。开发/测试数据库用 **H2 内存库（MySQL 兼容模式）**，生产用 **MySQL 8**，两套 DDL 分别放在 `db/migration/h2` 与 `db/migration/mysql`。

## Global Constraints

- Java 17，Spring Boot 3.3.x，groupId `com.local`，artifactId `cicd`，基础包 `com.local.cicd`
- 数据库只由 Flyway 管理，JPA `hibernate.ddl-auto=validate`，禁止自动建表
- 所有表 `utf8mb4`；`created_at/updated_at` 用 `DATETIME(6)`
- 布尔列用 `bit(1)`；字符串列必须在 DDL 里写长度，与实体 `@Column(length=...)` 一致
- 敏感字段（凭证、registry 密码、敏感变量值）一律 AES-256-GCM 加密后入库，密文格式 `v1:{base64(iv|ct)}`
- 变量 key 统一点号小写（`spring.datasource.password`）
- 所有文本文件使用 LF，仓库带 `.gitattributes`
- Windows 下 Maven 命令用 `mvnw.cmd`，文中统一写作 `./mvnw`
- **JDK 17 必须显式指定**：本机 `JAVA_HOME` 指向 1.8，所有 Maven 命令前先设 `JAVA_HOME=C:\Program Files\Java\jdk-17`；`mvn` 不在 PATH 上，生成 wrapper 时用 `.m2/wrapper/dists` 里的 `mvn.cmd` 绝对路径
- 时间用 `LocalDateTime`（不引入时区转换），时区概念只在 M3 的 tag 计算里出现
- 不写登录鉴权；不写前端页面（M7）

## 后续计划路线图（不在本计划内）

| 计划 | 内容 |
|---|---|
| M2 | `exec` 命令执行层、git mirror/clone、pom 版本解析、tag 生成 |
| M3 | Maven 构建、日志文件、SSE、构建状态机与调度 |
| M4 | docker build / push |
| M5 | 配置渲染接入部署目录、compose 校验与启动、部署记录 |
| M6 | webhook、取消、重跑、清理策略 |
| M7 | React 前端、Linux 部署 |

---

## 文件结构

```
backend/
  .mvn/wrapper/…                     Maven Wrapper
  mvnw, mvnw.cmd
  pom.xml
  src/main/java/com/local/cicd/
    CicdApplication.java
    common/
      CicdProperties.java            配置绑定（cicd.home / cicd.secret-key）
      SecretCipher.java              AES-GCM 加解密
      Masker.java                    敏感值脱敏
      Slug.java                      slug 生成
      PathGuard.java                 路径穿越防护
      ApiException.java              业务异常（含 httpStatus + code）
      GlobalExceptionHandler.java    统一错误响应
      ApiError.java                  错误响应体
    project/
      Project.java
      DockerfileMode.java
      ComposeMode.java
      ProjectRepository.java
      ProjectService.java
      ProjectController.java
      dto/ProjectRequest.java
      dto/ProjectResponse.java
      ResolvedProjectSettings.java
      ProjectSettingsResolver.java
    variable/
      ProjectVariable.java
      ProjectVariableRepository.java
      VariableService.java
      VariableController.java
      dto/VariableRequest.java
      dto/VariableResponse.java
      RenderedVariable.java          渲染输入（key + 已解密值）
    config/
      ConfigFormat.java
      ConfigAnchor.java
      ConfigOutput.java
      ConfigOutputRepository.java
      ConfigOutputService.java
      ConfigOutputController.java
      dto/ConfigOutputRequest.java
      dto/ConfigOutputResponse.java
      ConfigRenderer.java            接口
      EnvRenderer.java
      PropertiesRenderer.java
      YamlRenderer.java
      CustomTemplateRenderer.java
      RendererRegistry.java          按 format 分发
      ConfigRenderException.java
      ConfigPreviewService.java
      dto/PreviewResponse.java
      dto/PreviewFile.java
    registry/
      Registry.java
      RegistryRepository.java
      RegistryService.java
      RegistryController.java
      dto/RegistryRequest.java
      dto/RegistryResponse.java
      Credential.java / CredentialType.java
      CredentialRepository.java
      CredentialService.java
      CredentialController.java
      dto/CredentialRequest.java
      dto/CredentialResponse.java
  src/main/resources/
    application.yml
    application-prod.yml
    db/migration/mysql/V1__init_config.sql
    db/migration/h2/V1__init_config.sql
  src/test/java/com/local/cicd/
    support/AbstractIntegrationTest.java
    common/SecretCipherTest.java
    common/SlugTest.java
    common/PathGuardTest.java
    project/ProjectSettingsResolverTest.java
    config/EnvRendererTest.java
    config/YamlRendererTest.java
    config/PropertiesRendererTest.java
    config/CustomTemplateRendererTest.java
    project/ProjectControllerIT.java
    variable/VariableControllerIT.java
    config/ConfigOutputControllerIT.java
    config/PreviewControllerIT.java
    registry/CredentialRegistryIT.java
  src/test/resources/application-test.yml
```

---

### Task 1: 可启动骨架 + H2 开发库

**Files:**
- Create: `.gitattributes`
- Create: `backend/pom.xml`
- Create: `backend/src/main/java/com/local/cicd/CicdApplication.java`
- Create: `backend/src/main/resources/application.yml`
- Create: `backend/src/main/resources/application-prod.yml`
- Create: `backend/src/test/resources/application-test.yml`
- Create: `backend/src/test/java/com/local/cicd/support/AbstractIntegrationTest.java`
- Test: `backend/src/test/java/com/local/cicd/support/AbstractIntegrationTest.java`

**Interfaces:**
- Consumes: 无
- Produces: `AbstractIntegrationTest`（后续所有 IT 继承它，自带 MockMvc 与 H2 内存库）、`com.local.cicd.CicdApplication`

- [ ] **Step 1: 建目录与 `.gitattributes`**

仓库根写 `.gitattributes`：

```
* text=auto eol=lf
*.png binary
*.jar binary
```

- [ ] **Step 2: 写 `backend/pom.xml`**

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>

  <parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>3.3.5</version>
    <relativePath/>
  </parent>

  <groupId>com.local</groupId>
  <artifactId>cicd</artifactId>
  <version>0.1.0-SNAPSHOT</version>
  <name>cicd</name>

  <properties>
    <java.version>17</java.version>
  </properties>

  <dependencies>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-web</artifactId>
    </dependency>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-validation</artifactId>
    </dependency>
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-data-jpa</artifactId>
    </dependency>
    <dependency>
      <groupId>org.flywaydb</groupId>
      <artifactId>flyway-core</artifactId>
    </dependency>
    <dependency>
      <groupId>org.flywaydb</groupId>
      <artifactId>flyway-mysql</artifactId>
    </dependency>
    <dependency>
      <groupId>com.mysql</groupId>
      <artifactId>mysql-connector-j</artifactId>
      <scope>runtime</scope>
    </dependency>
    <dependency>
      <groupId>org.projectlombok</groupId>
      <artifactId>lombok</artifactId>
      <optional>true</optional>
    </dependency>

    <dependency>
      <groupId>com.h2database</groupId>
      <artifactId>h2</artifactId>
      <scope>runtime</scope>
    </dependency>
    <!-- 不需要 flyway-database-h2：H2 支持在 flyway-core 里，Maven Central 没有这个 artifact -->
    <dependency>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-test</artifactId>
      <scope>test</scope>
    </dependency>
  </dependencies>

  <build>
    <plugins>
      <plugin>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-maven-plugin</artifactId>
        <configuration>
          <excludes>
            <exclude>
              <groupId>org.projectlombok</groupId>
              <artifactId>lombok</artifactId>
            </exclude>
          </excludes>
        </configuration>
      </plugin>
      <plugin>
        <groupId>org.apache.maven.plugins</groupId>
        <artifactId>maven-surefire-plugin</artifactId>
        <configuration>
          <!-- 保留 surefire 默认模式（*Test / Test* / *Tests / *TestCase），再补 *IT -->
          <includes>
            <include>**/*Test.java</include>
            <include>**/Test*.java</include>
            <include>**/*Tests.java</include>
            <include>**/*TestCase.java</include>
            <include>**/*IT.java</include>
          </includes>
        </configuration>
      </plugin>
    </plugins>
  </build>
</project>
```

- [ ] **Step 3: 生成 Maven Wrapper**

Run（PowerShell，本机 mvn 不在 PATH 且默认 JDK 是 8）:

```powershell
$env:JAVA_HOME="C:\Program Files\Java\jdk-17"
$mvn="C:\Users\asd11\.m2\wrapper\dists\apache-maven-3.9.9\8e74001100ff70d6af083c5511fcc5ec49282d7017cde82c3698eee8fdf86698\bin\mvn.cmd"
cd backend; & $mvn -N wrapper:wrapper -Dmaven=3.9.9
```

Expected: 生成 `mvnw`、`mvnw.cmd`、`.mvn/wrapper/`。之后再执行 `./mvnw` 时会读 `.mvn/wrapper/maven-wrapper.properties` 自动下载/复用 Maven，但仍然需要 `JAVA_HOME` 指向 17。

- [ ] **Step 4: 写启动类**

```java
package com.local.cicd;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class CicdApplication {
    public static void main(String[] args) {
        SpringApplication.run(CicdApplication.class, args);
    }
}
```

- [ ] **Step 5: 写 `application.yml`**

```yaml
server:
  port: ${CICD_PORT:8080}

spring:
  datasource:
    url: jdbc:h2:mem:cicd;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1
    username: sa
    password:
  jpa:
    hibernate:
      ddl-auto: none
    open-in-view: false
  flyway:
    enabled: true
    locations: classpath:db/migration/h2
  jackson:
    default-property-inclusion: non_null

cicd:
  home: ${CICD_HOME:./data}
  secret-key: ${CICD_SECRET_KEY:}
```

生产 profile 单独一份 `application-prod.yml`（M3 部署时使用）：

```yaml
spring:
  datasource:
    url: ${SPRING_DATASOURCE_URL}
    username: ${SPRING_DATASOURCE_USERNAME}
    password: ${SPRING_DATASOURCE_PASSWORD}
  jpa:
    hibernate:
      ddl-auto: validate
  flyway:
    locations: classpath:db/migration/mysql
```

- [ ] **Step 6: 写测试配置与集成测试基类**

`src/test/resources/application-test.yml`：

```yaml
spring:
  datasource:
    url: jdbc:h2:mem:cicd_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1
    username: sa
    password:
  jpa:
    hibernate:
      ddl-auto: none
  flyway:
    enabled: true
    locations: classpath:db/migration/h2
cicd:
  home: ${java.io.tmpdir}/cicd-test
  secret-key: Y2ljZC10ZXN0LWtleS0wMTIzNDU2Nzg5YWJjZGVmZ2g=
```

（上面是 base64 编码的 32 字节测试密钥，仅供测试使用。）

`AbstractIntegrationTest.java`：

```java
package com.local.cicd.support;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void resetDatabase() {
        List<String> tables = jdbc.queryForList(
            "select table_name from information_schema.tables "
                + "where table_schema = 'public' and table_name <> 'flyway_schema_history'",
            String.class);
        jdbc.execute("SET REFERENTIAL_INTEGRITY FALSE");
        try {
            for (String table : tables) {
                jdbc.execute("TRUNCATE TABLE " + table);
            }
        } finally {
            jdbc.execute("SET REFERENTIAL_INTEGRITY TRUE");
        }
    }
}
```

`SET REFERENTIAL_INTEGRITY` 是 H2 专有语法，只出现在测试基类里，不要复制到生产代码。

每个用例前清空全部业务表，测试之间互不影响；**不要**改用 `@DirtiesContext`（会让全量测试慢到不可用）。

- [ ] **Step 7: 验证骨架能启动**

Run: `cd backend && ./mvnw -q -DskipTests package`
Expected: `BUILD SUCCESS`，产出 `target/cicd-0.1.0-SNAPSHOT.jar`。此时尚无迁移脚本，启动时 Flyway 只会警告 `No migrations found` 并正常启动（不会失败）——Task 2 补上脚本。

不安装 Docker，不需要任何外部数据库。

- [ ] **Step 8: Commit**

```bash
git add .gitattributes backend
git commit -m "chore: 初始化 Spring Boot 骨架与 H2 测试基座"
```

---

### Task 2: Flyway 初始化表结构

**Files:**
- Create: `backend/src/main/resources/db/migration/mysql/V1__init_config.sql`
- Create: `backend/src/main/resources/db/migration/h2/V1__init_config.sql`
- Test: `backend/src/test/java/com/local/cicd/support/SchemaSmokeIT.java`
- Test: `backend/src/test/java/com/local/cicd/support/MigrationParityTest.java`

**Interfaces:**
- Consumes: `AbstractIntegrationTest`
- Produces: 表 `git_credential`、`registry`、`project`、`project_variable`、`config_output`、`tag_sequence`（MySQL 与 H2 各一份，表名列名一致）

- [ ] **Step 1: 写失败的表存在性测试**

`SchemaSmokeIT.java`：

```java
package com.local.cicd.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class SchemaSmokeIT extends AbstractIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void createsAllConfigTables() {
        List<String> tables = jdbc.queryForList(
                "select table_name from information_schema.tables where table_schema = 'public'",
                String.class)
            .stream().map(String::toLowerCase).sorted().toList();

        assertThat(tables).contains(
            "config_output", "git_credential", "project", "project_variable",
            "registry", "tag_sequence", "flyway_schema_history");
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=SchemaSmokeIT`
Expected: FAIL，`ApplicationContext` 启动失败（无表 / validate 报错）

- [ ] **Step 3: 写迁移脚本**

`V1__init_config.sql`：

```sql
CREATE TABLE git_credential (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    name        VARCHAR(100) NOT NULL,
    type        VARCHAR(20)  NOT NULL,
    username    VARCHAR(200) NULL,
    secret_enc  TEXT         NOT NULL,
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
    seq_day     VARCHAR(6)   NOT NULL,
    last_seq    INT          NOT NULL,
    PRIMARY KEY (project_id, pom_version, seq_day),
    CONSTRAINT fk_tag_sequence_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
```

同一份表结构的 H2 版本（`db/migration/h2/V1__init_config.sql`）。H2 不支持 `ENGINE`、内联 `UNIQUE KEY`、内联 `KEY`，索引必须单独 `CREATE INDEX`；`BIT(1)`→`BOOLEAN`、`DATETIME(6)`→`TIMESTAMP(6)`、`TEXT`→`CLOB`：

```sql
CREATE TABLE git_credential (
    id          BIGINT        AUTO_INCREMENT PRIMARY KEY,
    name        VARCHAR(100)  NOT NULL,
    type        VARCHAR(20)   NOT NULL,
    username    VARCHAR(200),
    secret_enc  CLOB          NOT NULL,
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
    dockerfile_content CLOB,
    dockerfile_path    VARCHAR(300),
    compose_mode       VARCHAR(20),
    compose_content    CLOB,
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
    template    CLOB,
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
```

两份 DDL 的漂移由下一个步骤的守卫测试兜住。

- [ ] **Step 4: 写迁移一致性守卫**

`MigrationParityTest.java`（普通 JUnit，不启动 Spring，纯文本解析，秒级）：

```java
package com.local.cicd.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class MigrationParityTest {

    private static final Path ROOT = Path.of("src/main/resources/db/migration");
    private static final Pattern MIGRATION_FILE = Pattern.compile("^V\\d+__.+\\.sql$");
    private static final Pattern CREATE = Pattern.compile(
        "CREATE\\s+TABLE\\s+`?(\\w+)`?\\s*\\((.*?)\\)\\s*(ENGINE|;)", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern COLUMN = Pattern.compile(
        "^\\s*`?(\\w+)`?\\s+[A-Z]", Pattern.MULTILINE);
    private static final Set<String> NOT_COLUMNS = Set.of(
        "PRIMARY", "UNIQUE", "CONSTRAINT", "KEY", "INDEX", "FOREIGN", "CHECK");

    @Test
    void mysqlAndH2MigrationsDefineTheSameTablesAndColumns() throws IOException {
        Map<String, Set<String>> mysql = parse(ROOT.resolve("mysql"));
        Map<String, Set<String>> h2 = parse(ROOT.resolve("h2"));

        // 守卫必须先在"看得见"的前提下才可信：解析不到 = 直接失败，而不是空集合互相相等
        assertThat(mysql.keySet()).containsExactlyInAnyOrder(
            "git_credential", "registry", "project", "project_variable",
            "config_output", "tag_sequence");
        assertThat(h2.keySet()).isEqualTo(mysql.keySet());

        mysql.forEach((table, columns) -> {
            assertThat(columns).as("表 %s 解析出的列不能为空", table).isNotEmpty();
            assertThat(h2.get(table))
                .as("表 %s 的列必须与 MySQL 版一致", table)
                .isEqualTo(columns);
        });
    }

    private Map<String, Set<String>> parse(Path dir) throws IOException {
        Map<String, Set<String>> schema = new LinkedHashMap<>();
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(p -> MIGRATION_FILE.matcher(p.getFileName().toString()).matches())
                .sorted()
                .forEach(file -> {
                    try {
                        String sql = Files.readString(file, StandardCharsets.UTF_8);
                        Matcher table = CREATE.matcher(sql);
                        while (table.find()) {
                            Set<String> columns = new LinkedHashSet<>();
                            Matcher column = COLUMN.matcher(table.group(2));
                            while (column.find()) {
                                String name = column.group(1).toLowerCase();
                                if (!NOT_COLUMNS.contains(name.toUpperCase())) {
                                    columns.add(name);
                                }
                            }
                            schema.put(table.group(1).toLowerCase(), columns);
                        }
                    } catch (IOException e) {
                        throw new IllegalStateException(e);
                    }
                });
        }
        return schema;
    }
}
```

注意：`CREATE INDEX` 的列名不计入，因为 `CREATE` 正则只匹配 `CREATE TABLE`。类型差异（`BIT` vs `BOOLEAN`）被有意忽略——守卫只管「有没有这一列、名字对不对」。

- [ ] **Step 5: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=SchemaSmokeIT,MigrationParityTest`
Expected: PASS

还要做一次**反向验证**，证明守卫不是摆设：临时把 H2 DDL 里任意一列删掉，重跑，必须 FAIL；恢复后必须 PASS。没有这一步，就等于没写守卫——解析器失配时两边都是空集合，也会"通过"。

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/resources/db/migration backend/src/test/java/com/local/cicd/support
git commit -m "feat: 初始化配置域表结构（MySQL + H2 双份）"
```

---

### Task 3: 加密与脱敏

**Files:**
- Create: `backend/src/main/java/com/local/cicd/common/CicdProperties.java`
- Create: `backend/src/main/java/com/local/cicd/common/SecretCipher.java`
- Create: `backend/src/main/java/com/local/cicd/common/SecretCipherException.java`
- Create: `backend/src/main/java/com/local/cicd/common/Masker.java`
- Test: `backend/src/test/java/com/local/cicd/common/SecretCipherTest.java`
- Test: `backend/src/test/java/com/local/cicd/common/MaskerTest.java`

**Interfaces:**
- Produces:
  - `CicdProperties(String home, String secretKey)`
  - `SecretCipher.encrypt(String) : String`、`SecretCipher.decrypt(String) : String`（入参 null 返回 null）
  - `SecretCipherException extends RuntimeException`
  - `Masker.mask(String) : String`（null 返回 null，非空返回固定 8 个 `*`）

- [ ] **Step 1: 写失败测试**

`SecretCipherTest.java`：

```java
package com.local.cicd.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SecretCipherTest {

    private static final String KEY = "Y2ljZC10ZXN0LWtleS0wMTIzNDU2Nzg5YWJjZGVmZ2g=";
    private final SecretCipher cipher = new SecretCipher(new CicdProperties("/tmp", KEY));

    @Test
    void roundTripsUnicodeValue() {
        String plain = "密码-中文-!@#$%^&*()";
        String encrypted = cipher.encrypt(plain);

        assertThat(encrypted).startsWith("v1:").doesNotContain(plain);
        assertThat(cipher.decrypt(encrypted)).isEqualTo(plain);
    }

    @Test
    void producesDifferentCiphertextForSameInput() {
        assertThat(cipher.encrypt("same")).isNotEqualTo(cipher.encrypt("same"));
    }

    @Test
    void rejectsTamperedCiphertext() {
        String encrypted = cipher.encrypt("secret");
        String tampered = encrypted.substring(0, encrypted.length() - 4) + "AAAA";

        assertThatThrownBy(() -> cipher.decrypt(tampered))
            .isInstanceOf(SecretCipherException.class);
    }

    @Test
    void returnsNullForNullInput() {
        assertThat(cipher.encrypt(null)).isNull();
        assertThat(cipher.decrypt(null)).isNull();
    }

    @Test
    void rejectsKeyThatIsNot32Bytes() {
        assertThatThrownBy(() -> new SecretCipher(new CicdProperties("/tmp", "c2hvcnQ=")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CICD_SECRET_KEY");

        // 超长也必须拒绝：静默归一（如 SHA-256）会让误填的长口令混过去
        assertThatThrownBy(() -> new SecretCipher(new CicdProperties("/tmp",
            "MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDEyMzQ1Njc4OQ==")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CICD_SECRET_KEY");
    }
}
```

`MaskerTest.java`：

```java
package com.local.cicd.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MaskerTest {

    @Test
    void masksNonEmptyValueWithFixedWidth() {
        assertThat(Masker.mask("a")).isEqualTo("********");
        assertThat(Masker.mask("a-very-long-secret-value")).isEqualTo("********");
    }

    @Test
    void keepsNullAsNull() {
        assertThat(Masker.mask(null)).isNull();
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=SecretCipherTest,MaskerTest`
Expected: 编译失败，找不到 `CicdProperties` / `SecretCipher` / `Masker`

- [ ] **Step 3: 写实现**

`CicdProperties.java`：

```java
package com.local.cicd.common;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "cicd")
public record CicdProperties(String home, String secretKey) {
}
```

`SecretCipherException.java`：

```java
package com.local.cicd.common;

public class SecretCipherException extends RuntimeException {
    public SecretCipherException(String message, Throwable cause) {
        super(message, cause);
    }

    public SecretCipherException(String message) {
        super(message);
    }
}
```

`SecretCipher.java`：

```java
package com.local.cicd.common;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

@Component
public class SecretCipher {

    private static final String PREFIX = "v1:";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BYTES = 32;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public SecretCipher(CicdProperties properties) {
        this.key = new SecretKeySpec(decodeKey(properties.secretKey()), "AES");
    }

    private static byte[] decodeKey(String base64) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException("CICD_SECRET_KEY 未设置：需要 base64 编码的 32 字节密钥");
        }
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("CICD_SECRET_KEY 不是合法的 base64", e);
        }
        if (raw.length != KEY_BYTES) {
            throw new IllegalStateException(
                "CICD_SECRET_KEY 必须解码为 32 字节，当前为 " + raw.length + " 字节");
        }
        return raw;
    }

    public String encrypt(String plain) {
        if (plain == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] payload = ByteBuffer.allocate(iv.length + cipherText.length)
                .put(iv).put(cipherText).array();
            return PREFIX + Base64.getEncoder().encodeToString(payload);
        } catch (Exception e) {
            throw new SecretCipherException("加密失败", e);
        }
    }

    public String decrypt(String payload) {
        if (payload == null) {
            return null;
        }
        if (!payload.startsWith(PREFIX)) {
            throw new SecretCipherException("密文格式不支持，缺少 v1: 前缀");
        }
        try {
            byte[] raw = Base64.getDecoder().decode(payload.substring(PREFIX.length()));
            byte[] iv = new byte[IV_LENGTH];
            byte[] cipherText = new byte[raw.length - IV_LENGTH];
            ByteBuffer.wrap(raw).get(iv).get(cipherText);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new SecretCipherException("解密失败", e);
        }
    }
}
```

`Masker.java`：

```java
package com.local.cicd.common;

public final class Masker {

    public static final String MASK = "********";

    private Masker() {
    }

    public static String mask(String value) {
        return value == null ? null : MASK;
    }
}
```

- [ ] **Step 4: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=SecretCipherTest,MaskerTest`
Expected: PASS（6 个用例）

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/local/cicd/common backend/src/test/java/com/local/cicd/common
git commit -m "feat: AES-GCM 加密与脱敏工具"
```

---

### Task 4: 统一错误处理

**Files:**
- Create: `backend/src/main/java/com/local/cicd/common/ApiException.java`
- Create: `backend/src/main/java/com/local/cicd/common/ApiError.java`
- Create: `backend/src/main/java/com/local/cicd/common/GlobalExceptionHandler.java`
- Test: `backend/src/test/java/com/local/cicd/common/ErrorHandlerIT.java`

**Interfaces:**
- Produces:
  - `ApiException(HttpStatus status, String code, String message)`
  - `ApiError(int status, String code, String message)`
  - 错误响应体固定为 `ApiError` JSON：`{"status":404,"code":"PROJECT_NOT_FOUND","message":"..."}`
  - 静态便捷构造：`ApiException.notFound(code, message)`、`ApiException.badRequest(code, message)`、`ApiException.conflict(code, message)`

- [ ] **Step 1: 写失败测试**

`ErrorHandlerIT.java`：

```java
package com.local.cicd.common;

import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.support.AbstractIntegrationTest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@AutoConfigureMockMvc
@Import(ErrorHandlerIT.BoomController.class)
class ErrorHandlerIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Test
    void mapsApiExceptionToJsonBody() throws Exception {
        mvc.perform(get("/test/boom"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.status").value(404))
            .andExpect(jsonPath("$.code").value("THING_NOT_FOUND"))
            .andExpect(jsonPath("$.message").value("no such thing"));
    }

    @Test
    void unknownPathIs404Not500() throws Exception {
        mvc.perform(get("/definitely/not/here"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void unsupportedMethodIs405Not500() throws Exception {
        mvc.perform(delete("/test/boom"))
            .andExpect(status().isMethodNotAllowed())
            .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void validationFailureIs400WithStableMessage() throws Exception {
        mvc.perform(post("/test/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"\",\"size\":0}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            // 只钉顺序与分隔符，不绑 Bean Validation 的默认文案（受 locale 影响）
            .andExpect(jsonPath("$.message",
                matchesPattern("^name [^;]+; size [^;]+$")));
    }

    @Test
    void malformedJsonIs400Not500() throws Exception {
        mvc.perform(post("/test/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{not json"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("MALFORMED_JSON"));
    }

    @Test
    void wrongContentTypeIs415Not500() throws Exception {
        mvc.perform(post("/test/validate")
                .contentType(MediaType.TEXT_PLAIN)
                .content("plain"))
            .andExpect(status().isUnsupportedMediaType())
            .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    @Test
    void pathVariableTypeMismatchIs400() throws Exception {
        mvc.perform(get("/test/ids/abc"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
    }

    @Test
    void responseStatusExceptionKeepsItsStatus() throws Exception {
        mvc.perform(get("/test/teapot"))
            .andExpect(status().isIAmATeapot())
            .andExpect(jsonPath("$.code").value("HTTP_418"))
            .andExpect(jsonPath("$.message").value("short and stout"));
    }

    @Test
    void unexpectedExceptionDoesNotLeakInternals() throws Exception {
        mvc.perform(get("/test/explode"))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
            .andExpect(jsonPath("$.message").value("服务器内部错误"));
    }

    record DemoRequest(
        @NotBlank String name,
        @Min(1) int size) {
    }

    @RestController
    static class BoomController {
        @GetMapping("/test/boom")
        void boom() {
            throw ApiException.notFound("THING_NOT_FOUND", "no such thing");
        }

        @GetMapping("/test/explode")
        void explode() {
            throw new IllegalStateException("db password is hunter2");
        }

        @PostMapping(value = "/test/validate",
            consumes = MediaType.APPLICATION_JSON_VALUE)
        void validate(@Valid @RequestBody DemoRequest request) {
        }

        @GetMapping("/test/ids/{id}")
        void byId(@PathVariable Long id) {
        }

        @GetMapping("/test/teapot")
        void teapot() {
            throw new ResponseStatusException(HttpStatus.I_AM_A_TEAPOT, "short and stout");
        }
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=ErrorHandlerIT`
Expected: 编译失败，找不到 `ApiException`

- [ ] **Step 3: 写实现**

`ApiException.java`：

```java
package com.local.cicd.common;

import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public ApiException(HttpStatus status, String code, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
    }

    public static ApiException notFound(String code, String message) {
        return new ApiException(HttpStatus.NOT_FOUND, code, message);
    }

    public static ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
```

`ApiError.java`：

```java
package com.local.cicd.common;

public record ApiError(int status, String code, String message) {

    public ApiError {
        message = message == null || message.isBlank() ? "请求失败" : message;
    }
}
```

`GlobalExceptionHandler.java`：

```java
package com.local.cicd.common;

import java.util.stream.Collectors;
import com.local.cicd.config.ConfigRenderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.ErrorResponse;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiError> handleApi(ApiException e) {
        return ResponseEntity.status(e.status())
            .body(new ApiError(e.status().value(), e.code(), e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
            .map(fe -> fe.getField() + " " + fe.getDefaultMessage())
            .sorted()
            .collect(Collectors.joining("; "));
        return ResponseEntity.badRequest()
            .body(new ApiError(400, "VALIDATION_FAILED", message));
    }

    @ExceptionHandler(ConfigRenderException.class)
    public ResponseEntity<ApiError> handleRender(ConfigRenderException e) {
        return ResponseEntity.badRequest()
            .body(new ApiError(400, "RENDER_FAILED", e.getMessage()));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiError> handleNoResource(NoResourceFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
            .body(new ApiError(404, "NOT_FOUND", "资源不存在"));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiError> handleMethod(HttpRequestMethodNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
            .body(new ApiError(405, "METHOD_NOT_ALLOWED", "不支持的请求方法: " + e.getMethod()));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiError> handleMediaType(HttpMediaTypeNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
            .body(new ApiError(415, "UNSUPPORTED_MEDIA_TYPE", "不支持的 Content-Type"));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleUnreadable(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest()
            .body(new ApiError(400, "MALFORMED_JSON", "请求体无法解析"));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiError> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return ResponseEntity.badRequest()
            .body(new ApiError(400, "INVALID_PARAMETER",
                "参数 " + e.getName() + " 类型不正确"));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiError> handleStatus(ResponseStatusException e) {
        int status = e.getStatusCode().value();
        String message = e.getReason() != null ? e.getReason() : reason(status);
        return ResponseEntity.status(status)
            .body(new ApiError(status, "HTTP_" + status, message));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception e) {
        // 框架的 ErrorResponse 家族（含 MissingServletRequestParameterException、
        // HandlerMethodValidationException 等）按自身状态码返回，不要压成 500
        if (e instanceof ErrorResponse errorResponse) {
            int status = errorResponse.getStatusCode().value();
            return ResponseEntity.status(status)
                .body(new ApiError(status, "HTTP_" + status, reason(status)));
        }
        log.error("未处理异常", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(new ApiError(500, "INTERNAL_ERROR", "服务器内部错误"));
    }

    private static String reason(int status) {
        HttpStatus resolved = HttpStatus.resolve(status);
        return resolved == null ? "请求失败" : resolved.getReasonPhrase();
    }
}
```

注意：本步骤会引用 Task 9 才创建的 `ConfigRenderException`。先创建它的空壳：

`backend/src/main/java/com/local/cicd/config/ConfigRenderException.java`

```java
package com.local.cicd.config;

public class ConfigRenderException extends RuntimeException {
    public ConfigRenderException(String message) {
        super(message);
    }
}
```

- [ ] **Step 4: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=ErrorHandlerIT`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/local/cicd/common backend/src/main/java/com/local/cicd/config/ConfigRenderException.java backend/src/test/java/com/local/cicd/common/ErrorHandlerIT.java
git commit -m "feat: 统一 API 错误响应"
```

---

### Task 5: slug 与路径安全

**Files:**
- Create: `backend/src/main/java/com/local/cicd/common/Slug.java`
- Create: `backend/src/main/java/com/local/cicd/common/PathGuard.java`
- Test: `backend/src/test/java/com/local/cicd/common/SlugTest.java`
- Test: `backend/src/test/java/com/local/cicd/common/PathGuardTest.java`

**Interfaces:**
- Produces:
  - `Slug.from(String name) : String`（小写、非字母数字转 `-`、合并连续 `-`、去首尾 `-`、最长 64；结果为空时返回 `project`）
  - `Slug.withSuffix(String slug, int n) : String`（`n<=1` 返回原值，否则 `slug + "-" + n` 并截断到 64）
  - `PathGuard.resolveInside(Path base, String relative) : Path`（越界抛 `ApiException.badRequest("INVALID_PATH", ...)`）

- [ ] **Step 1: 写失败测试**

`SlugTest.java`：

```java
package com.local.cicd.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SlugTest {

    @Test
    void lowercasesAndReplacesSeparators() {
        assertThat(Slug.from("My Shop API")).isEqualTo("my-shop-api");
        assertThat(Slug.from("a__b..c")).isEqualTo("a-b-c");
        assertThat(Slug.from("  --Hello--  ")).isEqualTo("hello");
    }

    @Test
    void keepsChineseAndDigits() {
        assertThat(Slug.from("订单服务 v2")).isEqualTo("订单服务-v2");
    }

    @Test
    void fallsBackWhenEmpty() {
        assertThat(Slug.from("!!!")).isEqualTo("project");
    }

    @Test
    void truncatesTo64() {
        assertThat(Slug.from("x".repeat(100))).hasSize(64);
    }

    @Test
    void truncatesByCodePointNotUtf16Unit() {
        // U+10400 是增补平面字母（2 个 UTF-16 单元），按 code point 截断不能劈开代理对
        String result = Slug.from("\uD801\uDC00".repeat(100));

        assertThat(result.codePointCount(0, result.length())).isEqualTo(64);
        assertThat(result.length()).isEqualTo(128);
    }

    @Test
    void doesNotEndWithDashAfterTruncation() {
        assertThat(Slug.from("a".repeat(63) + "-b")).doesNotEndWith("-");
    }

    @Test
    void appendsSuffix() {
        assertThat(Slug.withSuffix("demo", 1)).isEqualTo("demo");
        assertThat(Slug.withSuffix("demo", 2)).isEqualTo("demo-2");
    }

    @Test
    void suffixKeepsTotalLengthWithin64() {
        String longSlug = "x".repeat(64);
        String result = Slug.withSuffix(longSlug, 1000);

        assertThat(result).hasSizeLessThanOrEqualTo(64);
        assertThat(result).endsWith("-1000");
    }
}
```

`PathGuardTest.java`：

```java
package com.local.cicd.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class PathGuardTest {

    private final Path base = Path.of("/srv/cicd/deploy/demo").toAbsolutePath();

    @Test
    void resolvesRelativePathInsideBase() {
        assertThat(PathGuard.resolveInside(base, "config/application-prod.yml"))
            .isEqualTo(base.resolve("config/application-prod.yml"));
    }

    @Test
    void rejectsDotDotEscape() {
        assertThatThrownBy(() -> PathGuard.resolveInside(base, "../other/x.yml"))
            .isInstanceOfSatisfying(ApiException.class, e ->
                assertThat(e.code()).isEqualTo("INVALID_PATH"));
    }

    @Test
    void rejectsNestedEscape() {
        assertThatThrownBy(() -> PathGuard.resolveInside(base, "config/../../x.yml"))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("越界");
    }

    @Test
    void rejectsAbsolutePathOnAnyPlatform() {
        // 用当前平台的根目录拼绝对路径：Windows 是 C:\，Linux 是 /
        String absolute = base.getRoot().resolve("etc/passwd").toString();

        assertThatThrownBy(() -> PathGuard.resolveInside(base, absolute))
            .isInstanceOf(ApiException.class);
    }

    @Test
    void rejectsBlankRelativePath() {
        assertThatThrownBy(() -> PathGuard.resolveInside(base, "  "))
            .isInstanceOf(ApiException.class);
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=SlugTest,PathGuardTest`
Expected: 编译失败

- [ ] **Step 3: 写实现**

`Slug.java`：

```java
package com.local.cicd.common;

import java.text.Normalizer;
import java.util.Locale;

public final class Slug {

    private static final int MAX = 64;
    private static final java.util.regex.Pattern SEPARATORS =
        java.util.regex.Pattern.compile("[^\\p{IsAlphabetic}\\p{IsDigit}]+");
    private static final java.util.regex.Pattern LEADING = java.util.regex.Pattern.compile("^-+");
    private static final java.util.regex.Pattern TRAILING = java.util.regex.Pattern.compile("-+$");

    private Slug() {
    }

    public static String from(String name) {
        if (name == null) {
            return "project";
        }
        String normalized = Normalizer.normalize(name, Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT);
        normalized = SEPARATORS.matcher(normalized).replaceAll("-");
        normalized = LEADING.matcher(normalized).replaceAll("");
        normalized = TRAILING.matcher(normalized).replaceAll("");
        if (normalized.isEmpty()) {
            return "project";
        }
        // 先按 code point 截断，再补一次去尾：避免劈开代理对，也避免截出结尾的 '-'
        return TRAILING.matcher(truncate(normalized, MAX)).replaceAll("");
    }

    public static String withSuffix(String slug, int n) {
        if (n <= 1) {
            return slug;
        }
        String suffix = "-" + n;
        int keep = MAX - suffix.length();
        if (keep <= 0) {
            return String.valueOf(n);
        }
        String head = TRAILING.matcher(truncate(slug, keep)).replaceAll("");
        return head.isEmpty() ? String.valueOf(n) : head + suffix;
    }

    private static String truncate(String value, int maxCodePoints) {
        if (value.codePointCount(0, value.length()) <= maxCodePoints) {
            return value;
        }
        return value.substring(0, value.offsetByCodePoints(0, maxCodePoints));
    }
}
```

`PathGuard.java`：

```java
package com.local.cicd.common;

import java.nio.file.Path;

public final class PathGuard {

    private PathGuard() {
    }

    public static Path resolveInside(Path base, String relative) {
        if (relative == null || relative.isBlank()) {
            throw ApiException.badRequest("INVALID_PATH", "路径不能为空");
        }
        Path normalizedBase = base.toAbsolutePath().normalize();
        Path candidate = normalizedBase.resolve(relative).normalize();
        if (!candidate.startsWith(normalizedBase)) {
            throw ApiException.badRequest("INVALID_PATH",
                "路径越界: " + relative + " 必须位于 " + normalizedBase);
        }
        return candidate;
    }
}
```

`toLowerCase` 作用在中文上无影响，`订单服务 v2` → `订单服务-v2` 成立。

- [ ] **Step 4: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=SlugTest,PathGuardTest`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/local/cicd/common backend/src/test/java/com/local/cicd/common
git commit -m "feat: slug 生成与路径越界防护"
```

---

### Task 6: 项目 CRUD

**Files:**
- Create: `backend/src/main/java/com/local/cicd/project/DockerfileMode.java`
- Create: `backend/src/main/java/com/local/cicd/project/ComposeMode.java`
- Create: `backend/src/main/java/com/local/cicd/project/Project.java`
- Create: `backend/src/main/java/com/local/cicd/project/ProjectRepository.java`
- Create: `backend/src/main/java/com/local/cicd/project/ProjectService.java`
- Create: `backend/src/main/java/com/local/cicd/project/ProjectController.java`
- Create: `backend/src/main/java/com/local/cicd/project/dto/ProjectRequest.java`
- Create: `backend/src/main/java/com/local/cicd/project/dto/ProjectResponse.java`
- Test: `backend/src/test/java/com/local/cicd/project/ProjectControllerIT.java`

**Interfaces:**
- Produces:
  - `Project` 实体（字段见下方，全部可空字段用包装类型）
  - `ProjectService`：`create(ProjectRequest) : Project`、`update(long, ProjectRequest) : Project`、`get(long) : Project`、`list() : List<Project>`、`delete(long)`
  - REST：`GET/POST /api/projects`，`GET/PUT/DELETE /api/projects/{id}`
  - `ProjectResponse.from(Project) : ProjectResponse`

- [ ] **Step 1: 写失败测试**

`ProjectControllerIT.java`：

```java
package com.local.cicd.project;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class ProjectControllerIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    private String createBody(String name) {
        return """
            {"name":"%s","repoUrl":"https://example.com/demo.git"}
            """.formatted(name);
    }

    @Test
    void createsProjectWithGeneratedSlug() throws Exception {
        mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content(createBody("My Shop API")))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.slug").value("my-shop-api"))
            .andExpect(jsonPath("$.name").value("My Shop API"));
    }

    @Test
    void deduplicatesSlugForSameName() throws Exception {
        mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content(createBody("Same Name"))).andExpect(status().isCreated());
        mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content(createBody("Same Name")))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.slug").value("same-name-2"));
    }

    @Test
    void rejectsMissingRepoUrl() throws Exception {
        mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"No Repo"}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void updatesAndReadsBackEmptyFieldsAsNull() throws Exception {
        String body = mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content(createBody("Upd")))
            .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));

        mvc.perform(put("/api/projects/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"Upd","repoUrl":"https://example.com/upd.git","envName":"prod"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.defaultBranch").doesNotExist())
            .andExpect(jsonPath("$.envName").value("prod"));

        mvc.perform(get("/api/projects/" + id))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.repoUrl").value("https://example.com/upd.git"));
    }

    @Test
    void deletesProject() throws Exception {
        String body = mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content(createBody("Del")))
            .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));

        mvc.perform(delete("/api/projects/" + id)).andExpect(status().isNoContent());
        mvc.perform(get("/api/projects/" + id))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("PROJECT_NOT_FOUND"));
    }

    @Test
    void listsProjects() throws Exception {
        mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content(createBody("List A"))).andExpect(status().isCreated());

        mvc.perform(get("/api/projects"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[*].name").value(hasItem("List A")));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=ProjectControllerIT`
Expected: 编译失败 / 404

- [ ] **Step 3: 写枚举与实体**

`DockerfileMode.java`：

```java
package com.local.cicd.project;

public enum DockerfileMode {
    REPO, OVERRIDE
}
```

`ComposeMode.java`：

```java
package com.local.cicd.project;

public enum ComposeMode {
    REPO, OVERRIDE
}
```

`Project.java`：

```java
package com.local.cicd.project;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "project")
@Getter
@Setter
@NoArgsConstructor
public class Project {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 64)
    private String slug;

    @Column(nullable = false, length = 500)
    private String repoUrl;

    private Long gitCredentialId;

    @Column(length = 200)
    private String defaultBranch;

    @Column(length = 200)
    private String modulePath;

    @Column(length = 1000)
    private String buildCommand;

    @Column(length = 200)
    private String jarGlob;

    private Boolean tagPushEnabled;

    private Long registryId;

    @Column(length = 200)
    private String imageName;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private DockerfileMode dockerfileMode;

    @Column(columnDefinition = "TEXT")
    private String dockerfileContent;

    @Column(length = 300)
    private String dockerfilePath;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private ComposeMode composeMode;

    @Column(columnDefinition = "TEXT")
    private String composeContent;

    @Column(length = 300)
    private String composePath;

    private Boolean deployEnabled;

    @Column(length = 50)
    private String envName;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
```

- [ ] **Step 4: 写 DTO**

`ProjectRequest.java`：

```java
package com.local.cicd.project.dto;

import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.DockerfileMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ProjectRequest(
    @NotBlank @Size(max = 100) String name,
    @NotBlank @Size(max = 500) String repoUrl,
    Long gitCredentialId,
    @Size(max = 200) String defaultBranch,
    @Size(max = 200) String modulePath,
    @Size(max = 1000) String buildCommand,
    @Size(max = 200) String jarGlob,
    Boolean tagPushEnabled,
    Long registryId,
    @Size(max = 200) String imageName,
    DockerfileMode dockerfileMode,
    String dockerfileContent,
    @Size(max = 300) String dockerfilePath,
    ComposeMode composeMode,
    String composeContent,
    @Size(max = 300) String composePath,
    Boolean deployEnabled,
    @Size(max = 50) String envName
) {
}
```

`ProjectResponse.java`：

```java
package com.local.cicd.project.dto;

import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.DockerfileMode;
import com.local.cicd.project.Project;
import java.time.LocalDateTime;

public record ProjectResponse(
    Long id,
    String name,
    String slug,
    String repoUrl,
    Long gitCredentialId,
    String defaultBranch,
    String modulePath,
    String buildCommand,
    String jarGlob,
    Boolean tagPushEnabled,
    Long registryId,
    String imageName,
    DockerfileMode dockerfileMode,
    String dockerfileContent,
    String dockerfilePath,
    ComposeMode composeMode,
    String composeContent,
    String composePath,
    Boolean deployEnabled,
    String envName,
    LocalDateTime createdAt,
    LocalDateTime updatedAt
) {
    public static ProjectResponse from(Project p) {
        return new ProjectResponse(
            p.getId(), p.getName(), p.getSlug(), p.getRepoUrl(), p.getGitCredentialId(),
            p.getDefaultBranch(), p.getModulePath(), p.getBuildCommand(), p.getJarGlob(),
            p.getTagPushEnabled(), p.getRegistryId(), p.getImageName(),
            p.getDockerfileMode(), p.getDockerfileContent(), p.getDockerfilePath(),
            p.getComposeMode(), p.getComposeContent(), p.getComposePath(),
            p.getDeployEnabled(), p.getEnvName(), p.getCreatedAt(), p.getUpdatedAt());
    }
}
```

- [ ] **Step 5: 写仓库、服务、控制器**

`ProjectRepository.java`：

```java
package com.local.cicd.project;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectRepository extends JpaRepository<Project, Long> {
    boolean existsBySlug(String slug);

    Optional<Project> findBySlug(String slug);
}
```

`ProjectService.java`：

```java
package com.local.cicd.project;

import com.local.cicd.common.ApiException;
import com.local.cicd.common.Slug;
import com.local.cicd.project.dto.ProjectRequest;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {

    private final ProjectRepository repository;

    public ProjectService(ProjectRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public Project create(ProjectRequest request) {
        Project project = new Project();
        project.setSlug(uniqueSlug(Slug.from(request.name())));
        apply(project, request);
        return repository.save(project);
    }

    @Transactional
    public Project update(long id, ProjectRequest request) {
        Project project = get(id);
        apply(project, request);
        return repository.save(project);
    }

    @Transactional(readOnly = true)
    public Project get(long id) {
        return repository.findById(id)
            .orElseThrow(() -> ApiException.notFound("PROJECT_NOT_FOUND", "项目不存在: " + id));
    }

    @Transactional(readOnly = true)
    public List<Project> list() {
        return repository.findAll();
    }

    @Transactional
    public void delete(long id) {
        repository.delete(get(id));
    }

    private String uniqueSlug(String base) {
        String candidate = base;
        int n = 1;
        while (repository.existsBySlug(candidate)) {
            n++;
            candidate = Slug.withSuffix(base, n);
        }
        return candidate;
    }

    private void apply(Project p, ProjectRequest r) {
        p.setName(r.name());
        p.setRepoUrl(r.repoUrl());
        p.setGitCredentialId(r.gitCredentialId());
        p.setDefaultBranch(r.defaultBranch());
        p.setModulePath(r.modulePath());
        p.setBuildCommand(r.buildCommand());
        p.setJarGlob(r.jarGlob());
        p.setTagPushEnabled(r.tagPushEnabled());
        p.setRegistryId(r.registryId());
        p.setImageName(r.imageName());
        p.setDockerfileMode(r.dockerfileMode());
        p.setDockerfileContent(r.dockerfileContent());
        p.setDockerfilePath(r.dockerfilePath());
        p.setComposeMode(r.composeMode());
        p.setComposeContent(r.composeContent());
        p.setComposePath(r.composePath());
        p.setDeployEnabled(r.deployEnabled());
        p.setEnvName(r.envName());
    }
}
```

`ProjectController.java`：

```java
package com.local.cicd.project;

import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.project.dto.ProjectResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectService service;

    public ProjectController(ProjectService service) {
        this.service = service;
    }

    @GetMapping
    public List<ProjectResponse> list() {
        return service.list().stream().map(ProjectResponse::from).toList();
    }

    @GetMapping("/{id}")
    public ProjectResponse get(@PathVariable long id) {
        return ProjectResponse.from(service.get(id));
    }

    @PostMapping
    public ResponseEntity<ProjectResponse> create(@Valid @RequestBody ProjectRequest request) {
        Project created = service.create(request);
        return ResponseEntity.created(URI.create("/api/projects/" + created.getId()))
            .body(ProjectResponse.from(created));
    }

    @PutMapping("/{id}")
    public ProjectResponse update(@PathVariable long id,
                                  @Valid @RequestBody ProjectRequest request) {
        return ProjectResponse.from(service.update(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
```

- [ ] **Step 6: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=ProjectControllerIT`
Expected: PASS（6 个用例）

- [ ] **Step 7: Commit**

```bash
git add backend/src/main/java/com/local/cicd/project backend/src/test/java/com/local/cicd/project
git commit -m "feat: 项目 CRUD 与 slug 去重"
```

---

### Task 7: 约定解析器

**Files:**
- Create: `backend/src/main/java/com/local/cicd/project/ResolvedProjectSettings.java`
- Create: `backend/src/main/java/com/local/cicd/project/ProjectSettingsResolver.java`
- Test: `backend/src/test/java/com/local/cicd/project/ProjectSettingsResolverTest.java`

**Interfaces:**
- Produces:
  - `ResolvedProjectSettings(String slug, String branch, String buildCommand, String jarGlob, String modulePath, String dockerfilePath, String composeFileName, String imageRepo, boolean tagPushEnabled, boolean deployEnabled, String envName)`
  - `ProjectSettingsResolver.resolve(Project project, RegistryView registry) : ResolvedProjectSettings`
  - `RegistryView(String host, String namespace)`（registry 为空时传 null）

- [ ] **Step 1: 写失败测试**

`ProjectSettingsResolverTest.java`：

```java
package com.local.cicd.project;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.registry.RegistryView;
import org.junit.jupiter.api.Test;

class ProjectSettingsResolverTest {

    private final ProjectSettingsResolver resolver = new ProjectSettingsResolver();

    private Project minimal() {
        Project p = new Project();
        p.setName("Demo");
        p.setSlug("demo");
        p.setRepoUrl("https://example.com/demo.git");
        return p;
    }

    @Test
    void appliesConventionsWhenEverythingIsNull() {
        ResolvedProjectSettings s = resolver.resolve(minimal(), null);

        assertThat(s.branch()).isEqualTo("main");
        assertThat(s.buildCommand())
            .isEqualTo("mvn -B -DskipTests -Dfile.encoding=UTF-8 clean package");
        assertThat(s.jarGlob()).isEqualTo("target/*.jar");
        assertThat(s.dockerfilePath()).isEqualTo("Dockerfile");
        assertThat(s.composeFileName()).isEqualTo("docker-compose.yml");
        assertThat(s.imageRepo()).isEqualTo("demo");
        assertThat(s.tagPushEnabled()).isTrue();
        assertThat(s.deployEnabled()).isTrue();
        assertThat(s.envName()).isEqualTo("prod");
    }

    @Test
    void explicitValuesWin() {
        Project p = minimal();
        p.setDefaultBranch("develop");
        p.setJarGlob("target/app.jar");
        p.setImageName("shop-api");
        p.setTagPushEnabled(false);
        p.setDeployEnabled(false);
        p.setEnvName("staging");
        p.setComposePath("deploy/compose.yml");

        ResolvedProjectSettings s = resolver.resolve(p, null);

        assertThat(s.branch()).isEqualTo("develop");
        assertThat(s.jarGlob()).isEqualTo("target/app.jar");
        assertThat(s.composeFileName()).isEqualTo("deploy/compose.yml");
        assertThat(s.imageRepo()).isEqualTo("shop-api");
        assertThat(s.tagPushEnabled()).isFalse();
        assertThat(s.deployEnabled()).isFalse();
        assertThat(s.envName()).isEqualTo("staging");
    }

    @Test
    void buildCommandAddsModuleFlags() {
        Project p = minimal();
        p.setModulePath("service-a");

        assertThat(resolver.resolve(p, null).buildCommand())
            .isEqualTo("mvn -B -DskipTests -Dfile.encoding=UTF-8 -pl service-a -am clean package");
    }

    @Test
    void customBuildCommandIsUsedVerbatim() {
        Project p = minimal();
        p.setModulePath("service-a");
        p.setBuildCommand("mvn -B clean package -DskipTests");

        assertThat(resolver.resolve(p, null).buildCommand())
            .isEqualTo("mvn -B clean package -DskipTests");
    }

    @Test
    void composesImageRepoWithRegistryNamespace() {
        Project p = minimal();

        assertThat(resolver.resolve(p, new RegistryView("registry.example.com", "team")).imageRepo())
            .isEqualTo("registry.example.com/team/demo");
    }

    @Test
    void fallsBackToSlugWhenNamespaceMissing() {
        Project p = minimal();
        p.setImageName("shop-api");

        assertThat(resolver.resolve(p, new RegistryView("registry.example.com", null)).imageRepo())
            .isEqualTo("registry.example.com/demo/shop-api");
    }

    @Test
    void blankValuesFallBackToConventions() {
        Project p = minimal();
        p.setDefaultBranch("  ");
        p.setJarGlob("");
        p.setBuildCommand("   ");
        p.setModulePath(" ");
        p.setComposePath("");
        p.setDockerfilePath("  ");

        ResolvedProjectSettings s = resolver.resolve(p, null);

        assertThat(s.branch()).isEqualTo("main");
        assertThat(s.jarGlob()).isEqualTo("target/*.jar");
        assertThat(s.buildCommand())
            .isEqualTo("mvn -B -DskipTests -Dfile.encoding=UTF-8 clean package");
        assertThat(s.modulePath()).isNull();
        assertThat(s.composeFileName()).isEqualTo("docker-compose.yml");
        assertThat(s.dockerfilePath()).isEqualTo("Dockerfile");
    }

    @Test
    void normalizesRegistryHost() {
        Project p = minimal();

        assertThat(resolver.resolve(p, new RegistryView("https://registry.example.com/", "team"))
            .imageRepo())
            .isEqualTo("registry.example.com/team/demo");
        assertThat(resolver.resolve(p, new RegistryView("http://registry.example.com", null))
            .imageRepo())
            .isEqualTo("registry.example.com/demo/demo");
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=ProjectSettingsResolverTest`
Expected: 编译失败

- [ ] **Step 3: 写实现**

`registry/RegistryView.java`：

```java
package com.local.cicd.registry;

public record RegistryView(String host, String namespace) {
}
```

`ResolvedProjectSettings.java`：

```java
package com.local.cicd.project;

public record ResolvedProjectSettings(
    String slug,
    String branch,
    String buildCommand,
    String jarGlob,
    String modulePath,
    String dockerfilePath,
    String composeFileName,
    String imageRepo,
    boolean tagPushEnabled,
    boolean deployEnabled,
    String envName
) {
}
```

`ProjectSettingsResolver.java`：

```java
package com.local.cicd.project;

import com.local.cicd.registry.RegistryView;
import org.springframework.stereotype.Component;

@Component
public class ProjectSettingsResolver {

    public ResolvedProjectSettings resolve(Project p, RegistryView registry) {
        String imageName = orDefault(p.getImageName(), p.getSlug());
        String modulePath = blankToNull(p.getModulePath());
        String imageRepo = registry == null
            ? imageName
            : normalizeHost(registry.host()) + "/"
                + orDefault(registry.namespace(), p.getSlug()) + "/" + imageName;

        return new ResolvedProjectSettings(
            p.getSlug(),
            orDefault(p.getDefaultBranch(), "main"),
            buildCommand(p, modulePath),
            orDefault(p.getJarGlob(), "target/*.jar"),
            modulePath,
            orDefault(p.getDockerfilePath(), "Dockerfile"),
            orDefault(p.getComposePath(), "docker-compose.yml"),
            imageRepo,
            orDefault(p.getTagPushEnabled(), true),
            orDefault(p.getDeployEnabled(), true),
            orDefault(p.getEnvName(), "prod"));
    }

    private String buildCommand(Project p, String modulePath) {
        if (hasText(p.getBuildCommand())) {
            return p.getBuildCommand();
        }
        String module = modulePath == null ? "" : " -pl " + modulePath + " -am";
        return "mvn -B -DskipTests -Dfile.encoding=UTF-8" + module + " clean package";
    }

    /** registry 允许填 https://host/ 这种形式，拼镜像名前统一剥掉 scheme 和尾斜杠。 */
    static String normalizeHost(String host) {
        if (host == null) {
            return null;
        }
        String value = host.trim();
        if (value.startsWith("https://")) {
            value = value.substring("https://".length());
        } else if (value.startsWith("http://")) {
            value = value.substring("http://".length());
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String blankToNull(String value) {
        return hasText(value) ? value : null;
    }

    private static String orDefault(String value, String fallback) {
        return hasText(value) ? value : fallback;
    }

    private static boolean orDefault(Boolean value, boolean fallback) {
        return value == null ? fallback : value;
    }
}
```

- [ ] **Step 4: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=ProjectSettingsResolverTest`
Expected: PASS（8 个用例）

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/local/cicd/project backend/src/main/java/com/local/cicd/registry/RegistryView.java backend/src/test/java/com/local/cicd/project
git commit -m "feat: 项目设置约定解析器"
```

---

### Task 8: 变量表 CRUD

**Files:**
- Create: `backend/src/main/java/com/local/cicd/variable/ProjectVariable.java`
- Create: `backend/src/main/java/com/local/cicd/variable/ProjectVariableRepository.java`
- Create: `backend/src/main/java/com/local/cicd/variable/VariableService.java`
- Create: `backend/src/main/java/com/local/cicd/variable/VariableController.java`
- Create: `backend/src/main/java/com/local/cicd/variable/RenderedVariable.java`
- Create: `backend/src/main/java/com/local/cicd/variable/dto/VariableRequest.java`
- Create: `backend/src/main/java/com/local/cicd/variable/dto/VariableResponse.java`
- Test: `backend/src/test/java/com/local/cicd/variable/VariableControllerIT.java`

**Interfaces:**
- Produces:
  - `ProjectVariable` 实体
  - `VariableService.list(long projectId) : List<ProjectVariable>`、`upsert(long projectId, VariableRequest) : ProjectVariable`、`delete(long projectId, String key)`、`loadForRender(long projectId) : List<RenderedVariable>`（已解密）
  - `RenderedVariable(String key, String value, boolean secret)`
  - REST：`GET/POST /api/projects/{projectId}/variables`，`DELETE /api/projects/{projectId}/variables/{key}`
  - 响应中 `isSecret=true` 时 `value` 为 `null`，只回 `hasValue: true`

- [ ] **Step 1: 写失败测试**

`VariableControllerIT.java`：

```java
package com.local.cicd.variable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

class VariableControllerIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private long createProject(String name) throws Exception {
        String body = mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"%s","repoUrl":"https://example.com/%s.git"}
                    """.formatted(name, name)))
            .andReturn().getResponse().getContentAsString();
        return Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));
    }

    private void upsert(long projectId, String key, String value, boolean secret) throws Exception {
        mvc.perform(post("/api/projects/" + projectId + "/variables")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"key":"%s","value":"%s","isSecret":%s}
                    """.formatted(key, value, secret)))
            .andExpect(status().isOk());
    }

    @Test
    void storesValueEncrypted() throws Exception {
        long id = createProject("Var Store");
        upsert(id, "db.password", "super-secret", true);

        String raw = jdbc.queryForObject(
            "select value_enc from project_variable where var_key = ?", String.class, "db.password");
        assertThat(raw).startsWith("v1:").doesNotContain("super-secret");
    }

    @Test
    void hidesSecretValueInResponse() throws Exception {
        long id = createProject("Var Hide");
        upsert(id, "db.password", "super-secret", true);

        mvc.perform(get("/api/projects/" + id + "/variables"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].key").value("db.password"))
            .andExpect(jsonPath("$[0].value").doesNotExist())
            .andExpect(jsonPath("$[0].hasValue").value(true));
    }

    @Test
    void returnsPlainValueForNonSecret() throws Exception {
        long id = createProject("Var Plain");
        upsert(id, "app.port", "8081", false);

        mvc.perform(get("/api/projects/" + id + "/variables"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].value").value("8081"));
    }

    @Test
    void upsertOverwritesExistingKey() throws Exception {
        long id = createProject("Var Overwrite");
        upsert(id, "app.port", "8081", false);
        upsert(id, "app.port", "9090", false);

        mvc.perform(get("/api/projects/" + id + "/variables"))
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].value").value("9090"));
    }

    @Test
    void deletesByKey() throws Exception {
        long id = createProject("Var Delete");
        upsert(id, "app.port", "8081", false);

        mvc.perform(delete("/api/projects/" + id + "/variables/app.port"))
            .andExpect(status().isNoContent());

        mvc.perform(get("/api/projects/" + id + "/variables"))
            .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void upsertResponseDoesNotLeakSecret() throws Exception {
        long id = createProject("Var Echo");

        mvc.perform(post("/api/projects/" + id + "/variables")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"key":"db.password","value":"super-secret","isSecret":true}
                    """))
            .andExpect(status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                .content().string(org.hamcrest.Matchers.not(
                    org.hamcrest.Matchers.containsString("super-secret"))));
    }

    @Test
    void returns404ForMissingProject() throws Exception {
        mvc.perform(get("/api/projects/999/variables"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("PROJECT_NOT_FOUND"));
    }

    @Test
    void rejectsMaskedPlaceholderAsSecretValue() throws Exception {
        long id = createProject("Var Placeholder");

        mvc.perform(post("/api/projects/" + id + "/variables")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"key":"db.password","value":"********","isSecret":true}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("SECRET_PLACEHOLDER_REJECTED"));
    }

    @Test
    void rejectsInvalidKey() throws Exception {
        long id = createProject("Var BadKey");

        mvc.perform(post("/api/projects/" + id + "/variables")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"key":"Bad Key!","value":"x","isSecret":false}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_VARIABLE_KEY"));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=VariableControllerIT`
Expected: 编译失败

- [ ] **Step 3: 写实体与仓库**

`ProjectVariable.java`：

```java
package com.local.cicd.variable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "project_variable")
@Getter
@Setter
@NoArgsConstructor
public class ProjectVariable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long projectId;

    @Column(name = "var_key", nullable = false, length = 200)
    private String key;

    @Column(nullable = false, length = 4000)
    private String valueEnc;

    @Column(nullable = false)
    private Boolean isSecret;

    @Column(length = 500)
    private String remark;
}
```

`ProjectVariableRepository.java`：

```java
package com.local.cicd.variable;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectVariableRepository extends JpaRepository<ProjectVariable, Long> {

    List<ProjectVariable> findByProjectIdOrderByKeyAsc(Long projectId);

    Optional<ProjectVariable> findByProjectIdAndKey(Long projectId, String key);

    void deleteByProjectIdAndKey(Long projectId, String key);
}
```

- [ ] **Step 4: 写服务与 DTO**

`RenderedVariable.java`：

```java
package com.local.cicd.variable;

public record RenderedVariable(String key, String value, boolean secret) {
}
```

`dto/VariableRequest.java`：

```java
package com.local.cicd.variable.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record VariableRequest(
    @NotBlank @Size(max = 200) String key,
    @NotNull String value,
    @NotNull Boolean isSecret,
    @Size(max = 500) String remark
) {
}
```

`dto/VariableResponse.java`：

```java
package com.local.cicd.variable.dto;

import com.local.cicd.variable.ProjectVariable;

public record VariableResponse(String key, String value, boolean isSecret,
                               boolean hasValue, String remark) {

    public static VariableResponse of(ProjectVariable v, String plainValue) {
        boolean secret = Boolean.TRUE.equals(v.getIsSecret());
        return new VariableResponse(
            v.getKey(),
            secret ? null : plainValue,
            secret,
            v.getValueEnc() != null && !v.getValueEnc().isBlank(),
            v.getRemark());
    }
}
```

`VariableService.java`：

```java
package com.local.cicd.variable;

import com.local.cicd.common.ApiException;
import com.local.cicd.common.Masker;
import com.local.cicd.common.SecretCipher;
import com.local.cicd.project.ProjectService;
import com.local.cicd.variable.dto.VariableRequest;
import com.local.cicd.variable.dto.VariableResponse;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VariableService {

    private static final Pattern KEY_PATTERN =
        Pattern.compile("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9_]*)*$");

    private final ProjectVariableRepository repository;
    private final ProjectService projectService;
    private final SecretCipher cipher;

    public VariableService(ProjectVariableRepository repository,
                           ProjectService projectService,
                           SecretCipher cipher) {
        this.repository = repository;
        this.projectService = projectService;
        this.cipher = cipher;
    }

    @Transactional(readOnly = true)
    public List<VariableResponse> list(long projectId) {
        projectService.get(projectId);
        return repository.findByProjectIdOrderByKeyAsc(projectId).stream()
            // 敏感值不需要解密：hasValue 只看有没有密文
            .map(v -> VariableResponse.of(v,
                Boolean.TRUE.equals(v.getIsSecret()) ? null : cipher.decrypt(v.getValueEnc())))
            .toList();
    }

    @Transactional
    public VariableResponse upsert(long projectId, VariableRequest request) {
        projectService.get(projectId);
        if (!KEY_PATTERN.matcher(request.key()).matches()) {
            throw ApiException.badRequest("INVALID_VARIABLE_KEY",
                "变量 key 只能是小写点号命名，例如 spring.datasource.password");
        }
        if (Masker.MASK.equals(request.value())) {
            throw ApiException.badRequest("SECRET_PLACEHOLDER_REJECTED",
                "变量值不能是脱敏占位符，请重新输入");
        }
        if (Boolean.TRUE.equals(request.isSecret())
            && (request.value() == null || request.value().isBlank())) {
            throw ApiException.badRequest("SECRET_PLACEHOLDER_REJECTED", "敏感值不能为空");
        }
        ProjectVariable variable = repository.findByProjectIdAndKey(projectId, request.key())
            .orElseGet(() -> {
                ProjectVariable v = new ProjectVariable();
                v.setProjectId(projectId);
                v.setKey(request.key());
                return v;
            });
        variable.setValueEnc(cipher.encrypt(request.value()));
        variable.setIsSecret(request.isSecret());
        variable.setRemark(request.remark());
        ProjectVariable saved = repository.save(variable);
        return VariableResponse.of(saved, request.value());
    }

    @Transactional
    public void delete(long projectId, String key) {
        projectService.get(projectId);
        repository.findByProjectIdAndKey(projectId, key).ifPresent(repository::delete);
    }

    @Transactional(readOnly = true)
    public List<RenderedVariable> loadForRender(long projectId) {
        return repository.findByProjectIdOrderByKeyAsc(projectId).stream()
            .map(v -> new RenderedVariable(
                v.getKey(),
                cipher.decrypt(v.getValueEnc()),
                Boolean.TRUE.equals(v.getIsSecret())))
            .toList();
    }
}
```

`VariableController.java`：

```java
package com.local.cicd.variable;

import com.local.cicd.variable.dto.VariableRequest;
import com.local.cicd.variable.dto.VariableResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/variables")
public class VariableController {

    private final VariableService service;

    public VariableController(VariableService service) {
        this.service = service;
    }

    @GetMapping
    public List<VariableResponse> list(@PathVariable long projectId) {
        return service.list(projectId);
    }

    @PostMapping
    public VariableResponse upsert(@PathVariable long projectId,
                                   @Valid @RequestBody VariableRequest request) {
        return service.upsert(projectId, request);
    }

    @DeleteMapping("/{key}")
    public ResponseEntity<Void> delete(@PathVariable long projectId,
                                       @PathVariable String key) {
        service.delete(projectId, key);
        return ResponseEntity.noContent().build();
    }
}
```

- [ ] **Step 5: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=VariableControllerIT`
Expected: PASS（6 个用例）

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/java/com/local/cicd/variable backend/src/test/java/com/local/cicd/variable
git commit -m "feat: 变量表 CRUD 与加密存储"
```

---

### Task 9: 四种配置渲染器

**Files:**
- Create: `backend/src/main/java/com/local/cicd/config/ConfigFormat.java`
- Create: `backend/src/main/java/com/local/cicd/config/ConfigRenderer.java`
- Create: `backend/src/main/java/com/local/cicd/config/EnvRenderer.java`
- Create: `backend/src/main/java/com/local/cicd/config/PropertiesRenderer.java`
- Create: `backend/src/main/java/com/local/cicd/config/YamlRenderer.java`
- Create: `backend/src/main/java/com/local/cicd/config/CustomTemplateRenderer.java`
- Create: `backend/src/main/java/com/local/cicd/config/RendererRegistry.java`
- Test: `backend/src/test/java/com/local/cicd/config/EnvRendererTest.java`
- Test: `backend/src/test/java/com/local/cicd/config/PropertiesRendererTest.java`
- Test: `backend/src/test/java/com/local/cicd/config/YamlRendererTest.java`
- Test: `backend/src/test/java/com/local/cicd/config/CustomTemplateRendererTest.java`

**Interfaces:**
- Produces:
  - `ConfigFormat { ENV, PROPERTIES, YML, CUSTOM }`
  - `ConfigRenderer.render(String template, List<RenderedVariable> variables) : String`
  - `RendererRegistry.rendererFor(ConfigFormat) : ConfigRenderer`
  - 渲染失败抛 `ConfigRenderException`
  - `EnvRenderer.toEnvKey(String key) : String`（包级可见静态方法，供测试直接断言）

- [ ] **Step 1: 写失败测试**

`EnvRendererTest.java`：

```java
package com.local.cicd.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.variable.RenderedVariable;
import java.util.List;
import org.junit.jupiter.api.Test;

class EnvRendererTest {

    private final EnvRenderer renderer = new EnvRenderer();

    @Test
    void convertsDottedKeysToUpperSnakeAndSorts() {
        String out = renderer.render(null, List.of(
            new RenderedVariable("spring.datasource.password", "p@ss", true),
            new RenderedVariable("app.port", "8081", false)));

        assertThat(out).isEqualTo("""
            APP_PORT=8081
            SPRING_DATASOURCE_PASSWORD=p@ss
            """);
    }

    @Test
    void quotesValuesWithWhitespaceOrSpecialChars() {
        String out = renderer.render(null, List.of(
            new RenderedVariable("app.name", "my shop", false),
            new RenderedVariable("app.path", "/opt/app", false)));

        assertThat(out).isEqualTo("""
            APP_NAME="my shop"
            APP_PATH=/opt/app
            """);
    }

    @Test
    void keepsEmptyValue() {
        assertThat(renderer.render(null, List.of(new RenderedVariable("app.empty", "", false))))
            .isEqualTo("APP_EMPTY=\n");
    }

    @Test
    void convertsIllegalCharactersToUnderscore() {
        assertThat(renderer.render(null, List.of(new RenderedVariable("app-name.v2", "x", false))))
            .isEqualTo("APP_NAME_V2=x\n");
    }

    @Test
    void escapesDollarForComposeInterpolation() {
        String out = renderer.render(null, List.of(
            new RenderedVariable("db.password", "p@ss$word", true)));

        // compose 对双引号内的 $ 同样做插值，必须输出 $$
        assertThat(out).isEqualTo("DB_PASSWORD=\"p@ss$$word\"\n");
    }

    @Test
    void escapesNewlinesSoOneValueStaysOneLine() {
        String out = renderer.render(null, List.of(
            new RenderedVariable("app.cert", "line1\nline2", false)));

        // 多行值必须压成一行，否则 compose 会把 line2 当成新的键
        assertThat(out).isEqualTo("APP_CERT=\"line1\\nline2\"\n");
    }

    @Test
    void rejectsKeyCollisionAfterConversion() {
        assertThatThrownBy(() -> renderer.render(null, List.of(
            new RenderedVariable("app.name", "a", false),
            new RenderedVariable("app_name", "b", false))))
            .isInstanceOf(ConfigRenderException.class)
            .hasMessageContaining("冲突");
    }
}
```

`PropertiesRendererTest.java`：

```java
package com.local.cicd.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.variable.RenderedVariable;
import java.util.List;
import org.junit.jupiter.api.Test;

class PropertiesRendererTest {

    @Test
    void writesKeyValueLinesSorted() {
        String out = new PropertiesRenderer().render(null, List.of(
            new RenderedVariable("spring.datasource.url", "jdbc:mysql://db:3306/x", false),
            new RenderedVariable("app.name", "demo", false)));

        assertThat(out).isEqualTo("""
            app.name=demo
            spring.datasource.url=jdbc:mysql://db:3306/x
            """);
    }

    @Test
    void escapesBackslashAndNewline() {
        String out = new PropertiesRenderer()
            .render(null, List.of(new RenderedVariable("app.win", "C:\\tmp\nnext", false)));

        assertThat(out).isEqualTo("app.win=C:\\\\tmp\\nnext\n");
    }

    @Test
    void escapesLeadingWhitespace() {
        String out = new PropertiesRenderer()
            .render(null, List.of(new RenderedVariable("app.indented", "  two spaces", false)));

        // 首字符空格必须转义，否则 Properties loader 会在 = 之后吞掉它
        assertThat(out).isEqualTo("app.indented=\\  two spaces\n");
    }
}
```

`YamlRendererTest.java`：

```java
package com.local.cicd.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.variable.RenderedVariable;
import java.util.List;
import org.junit.jupiter.api.Test;

class YamlRendererTest {

    private final YamlRenderer renderer = new YamlRenderer();

    @Test
    void buildsNestedStructureSortedByKey() {
        String out = renderer.render(null, List.of(
            new RenderedVariable("spring.datasource.url", "jdbc:mysql://x", false),
            new RenderedVariable("app.name", "demo", false),
            new RenderedVariable("spring.datasource.password", "secret", true)));

        assertThat(out).isEqualTo("""
            app:
              name: demo
            spring:
              datasource:
                password: secret
                url: jdbc:mysql://x
            """);
    }

    @Test
    void rejectsKeyThatIsBothValueAndParent() {
        assertThatThrownBy(() -> renderer.render(null, List.of(
            new RenderedVariable("app", "scalar", false),
            new RenderedVariable("app.name", "demo", false))))
            .isInstanceOf(ConfigRenderException.class)
            .hasMessageContaining("冲突");
    }
}
```

`CustomTemplateRendererTest.java`：

```java
package com.local.cicd.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.variable.RenderedVariable;
import java.util.List;
import org.junit.jupiter.api.Test;

class CustomTemplateRendererTest {

    private final CustomTemplateRenderer renderer = new CustomTemplateRenderer();

    @Test
    void replacesPlaceholders() {
        String out = renderer.render("port: {{app.port}}\nname: {{app.name}}",
            List.of(new RenderedVariable("app.port", "8081", false),
                    new RenderedVariable("app.name", "demo", false)));

        assertThat(out).isEqualTo("port: 8081\nname: demo");
    }

    @Test
    void failsOnUnknownPlaceholder() {
        assertThatThrownBy(() -> renderer.render("x: {{missing.key}}", List.of()))
            .isInstanceOf(ConfigRenderException.class)
            .hasMessageContaining("missing.key");
    }

    @Test
    void leavesVariablesThatAreNotReferencedUnused() {
        assertThat(renderer.render("ok", List.of(new RenderedVariable("a.b", "1", false))))
            .isEqualTo("ok");
    }

    @Test
    void treatsDollarAndBackslashInValueAsLiteral() {
        assertThat(renderer.render("x={{a.b}}", List.of(
            new RenderedVariable("a.b", "a$b\\c", false))))
            .isEqualTo("x=a$b\\c");
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=EnvRendererTest,PropertiesRendererTest,YamlRendererTest,CustomTemplateRendererTest`
Expected: 编译失败

- [ ] **Step 3: 写接口与分发**

`ConfigFormat.java`：

```java
package com.local.cicd.config;

public enum ConfigFormat {
    ENV, PROPERTIES, YML, CUSTOM
}
```

`ConfigRenderer.java`：

```java
package com.local.cicd.config;

import com.local.cicd.variable.RenderedVariable;
import java.util.List;

public interface ConfigRenderer {
    String render(String template, List<RenderedVariable> variables);
}
```

`RendererRegistry.java`：

```java
package com.local.cicd.config;

import java.util.EnumMap;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class RendererRegistry {

    private final Map<ConfigFormat, ConfigRenderer> renderers = new EnumMap<>(ConfigFormat.class);

    public RendererRegistry() {
        renderers.put(ConfigFormat.ENV, new EnvRenderer());
        renderers.put(ConfigFormat.PROPERTIES, new PropertiesRenderer());
        renderers.put(ConfigFormat.YML, new YamlRenderer());
        renderers.put(ConfigFormat.CUSTOM, new CustomTemplateRenderer());
    }

    public ConfigRenderer rendererFor(ConfigFormat format) {
        ConfigRenderer renderer = renderers.get(format);
        if (renderer == null) {
            throw new ConfigRenderException("不支持的配置格式: " + format);
        }
        return renderer;
    }
}
```

- [ ] **Step 4: 写 ENV 渲染器**

```java
package com.local.cicd.config;

import com.local.cicd.variable.RenderedVariable;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public class EnvRenderer implements ConfigRenderer {

    private static final Pattern SAFE_VALUE = Pattern.compile("^[A-Za-z0-9_./:@+,=~-]*$");

    @Override
    public String render(String template, List<RenderedVariable> variables) {
        StringBuilder out = new StringBuilder();
        Set<String> seen = new HashSet<>();
        variables.stream()
            .sorted(Comparator.comparing(RenderedVariable::key))
            .forEach(v -> {
                String envKey = toEnvKey(v.key());
                if (!seen.add(envKey)) {
                    throw new ConfigRenderException(
                        "变量 key 转换后冲突: " + v.key() + " -> " + envKey);
                }
                out.append(envKey).append('=').append(quote(v.value())).append('\n');
            });
        return out.toString();
    }

    static String toEnvKey(String key) {
        return key.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "_");
    }

    private static String quote(String value) {
        if (SAFE_VALUE.matcher(value).matches()) {
            return value;
        }
        // compose 会解析 .env 里的 $ 做二次插值，必须写成 $$；双引号内同样生效
        // 换行必须转义成字面 \n，否则 compose 会把下一行当成新的 KEY=VALUE
        return "\"" + value.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("$", "$$")
            .replace("\r\n", "\\n")
            .replace("\n", "\\n")
            .replace("\r", "\\r") + "\"";
    }
}
```

- [ ] **Step 5: 写 Properties 渲染器**

```java
package com.local.cicd.config;

import com.local.cicd.variable.RenderedVariable;
import java.util.Comparator;
import java.util.List;

public class PropertiesRenderer implements ConfigRenderer {

    @Override
    public String render(String template, List<RenderedVariable> variables) {
        StringBuilder out = new StringBuilder();
        variables.stream()
            .sorted(Comparator.comparing(RenderedVariable::key))
            .forEach(v -> out.append(escape(v.key())).append('=')
                .append(escape(v.value())).append('\n'));
        return out.toString();
    }

    private static String escape(String raw) {
        StringBuilder out = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    // 值首字符若是空白，必须转义，否则 Properties loader 会在分隔符后吞掉它
                    if (i == 0 && (c == ' ' || c == '#' || c == '!')) {
                        out.append('\\');
                    }
                    out.append(c);
                }
            }
        }
        return out.toString();
    }
}
```

- [ ] **Step 6: 写 YAML 渲染器**

```java
package com.local.cicd.config;

import com.local.cicd.variable.RenderedVariable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

public class YamlRenderer implements ConfigRenderer {

    @Override
    public String render(String template, List<RenderedVariable> variables) {
        Map<String, Object> root = new LinkedHashMap<>();
        variables.stream()
            .sorted((a, b) -> a.key().compareTo(b.key()))
            .forEach(v -> put(root, v.key().split("\\."), v.value(), v.key()));
        return dump(root);
    }

    @SuppressWarnings("unchecked")
    private static void put(Map<String, Object> node, String[] parts, String value, String fullKey) {
        for (int i = 0; i < parts.length - 1; i++) {
            Object existing = node.get(parts[i]);
            if (existing == null) {
                Map<String, Object> child = new TreeMap<>();
                node.put(parts[i], child);
                node = child;
            } else if (existing instanceof Map) {
                node = (Map<String, Object>) existing;
            } else {
                throw new ConfigRenderException(
                    "变量 key 层级冲突: " + fullKey + " 与 " + String.join(".", parts) + " 冲突");
            }
        }
        String leaf = parts[parts.length - 1];
        if (node.get(leaf) instanceof Map) {
            throw new ConfigRenderException("变量 key 层级冲突: " + fullKey + " 已是父节点");
        }
        node.put(leaf, value);
    }

    private static String dump(Map<String, Object> root) {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setIndent(2);
        options.setPrettyFlow(true);
        options.setSplitLines(false);
        return new Yaml(options).dump(root);
    }
}
```

- [ ] **Step 7: 写自定义模板渲染器**

```java
package com.local.cicd.config;

import com.local.cicd.variable.RenderedVariable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class CustomTemplateRenderer implements ConfigRenderer {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([^}]+?)\\s*}}");

    @Override
    public String render(String template, List<RenderedVariable> variables) {
        if (template == null) {
            throw new ConfigRenderException("自定义模板内容不能为空");
        }
        Map<String, String> values = new HashMap<>();
        variables.forEach(v -> values.put(v.key(), v.value()));

        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            if (!values.containsKey(key)) {
                throw new ConfigRenderException("模板引用了未定义的变量: " + key);
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(values.get(key)));
        }
        matcher.appendTail(out);
        return out.toString();
    }
}
```

- [ ] **Step 8: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=EnvRendererTest,PropertiesRendererTest,YamlRendererTest,CustomTemplateRendererTest`
Expected: PASS（15 个用例：env 6 + properties 3 + yml 2 + custom 4）

若 YAML 输出末行多一个 `\n` 或少了，按 `yaml.dump` 实际输出调整断言——断言的是行为契约（层级、排序），末尾换行允许差异时可改用 `assertThat(out).isEqualTo(...)` 对比 trim 后的值并在断言前 `strip()`。

- [ ] **Step 9: Commit**

```bash
git add backend/src/main/java/com/local/cicd/config backend/src/test/java/com/local/cicd/config
git commit -m "feat: env/properties/yml/自定义模板四种配置渲染器"
```

---

### Task 10: 配置输出 CRUD

**Files:**
- Create: `backend/src/main/java/com/local/cicd/config/ConfigAnchor.java`
- Create: `backend/src/main/java/com/local/cicd/config/ConfigOutput.java`
- Create: `backend/src/main/java/com/local/cicd/config/ConfigOutputRepository.java`
- Create: `backend/src/main/java/com/local/cicd/config/ConfigOutputService.java`
- Create: `backend/src/main/java/com/local/cicd/config/ConfigOutputController.java`
- Create: `backend/src/main/java/com/local/cicd/config/dto/ConfigOutputRequest.java`
- Create: `backend/src/main/java/com/local/cicd/config/dto/ConfigOutputResponse.java`
- Test: `backend/src/test/java/com/local/cicd/config/ConfigOutputControllerIT.java`

**Interfaces:**
- Produces:
  - `ConfigAnchor { BUILD, DEPLOY }`，未指定时默认 `DEPLOY`
  - `ConfigOutputService.list(long) : List<ConfigOutput>`、`create(long, ConfigOutputRequest)`、`update(long projectId, long id, ConfigOutputRequest)`、`delete(long projectId, long id)`、`enabledFor(long projectId, ConfigAnchor) : List<ConfigOutput>`
  - REST：`GET/POST /api/projects/{projectId}/config-outputs`，`PUT/DELETE /api/projects/{projectId}/config-outputs/{id}`
  - 校验：`CUSTOM` 必须有 `template`；非 `CUSTOM` 的 `template` 必须为 null（服务层强制清空）

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class ConfigOutputControllerIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    private long createProject(String name) throws Exception {
        String body = mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"%s","repoUrl":"https://example.com/%s.git"}
                    """.formatted(name, name)))
            .andReturn().getResponse().getContentAsString();
        return Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));
    }

    @Test
    void createsEnvOutputWithDeployAnchorByDefault() throws Exception {
        long p = createProject("Cfg Env");

        mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"app-env","format":"ENV","targetPath":".env","enabled":true,"sort":0}
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.anchor").value("DEPLOY"))
            .andExpect(jsonPath("$.template").doesNotExist());
    }

    @Test
    void requiresTemplateForCustomFormat() throws Exception {
        long p = createProject("Cfg Custom");

        mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"custom","format":"CUSTOM","targetPath":"config/x.yml","enabled":true,"sort":0}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("TEMPLATE_REQUIRED"));
    }

    @Test
    void clearsTemplateForNonCustomFormat() throws Exception {
        long p = createProject("Cfg Clear");
        String body = mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"app-yml","format":"YML","anchor":"DEPLOY",
                     "targetPath":"config/application-prod.yml","template":"ignored","enabled":true,"sort":0}
                    """))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();

        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));
        mvc.perform(get("/api/projects/" + p + "/config-outputs"))
            .andExpect(jsonPath("$[0].template").doesNotExist())
            .andExpect(jsonPath("$[0].id").value(id));
    }

    @Test
    void rejectsInvalidTargetPath() throws Exception {
        long p = createProject("Cfg BadPath");

        mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"bad","format":"ENV","targetPath":"../outside/.env","enabled":true,"sort":0}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_PATH"));
    }

    @Test
    void updatesOutput() throws Exception {
        long p = createProject("Cfg Update");
        String body = mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"a","format":"ENV","targetPath":".env","enabled":true,"sort":0}
                    """))
            .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));

        mvc.perform(put("/api/projects/" + p + "/config-outputs/" + id)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"a2","format":"YML","anchor":"BUILD",
                     "targetPath":"src/main/resources/application-prod.yml","enabled":false,"sort":1}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("a2"))
            .andExpect(jsonPath("$.anchor").value("BUILD"))
            .andExpect(jsonPath("$.enabled").value(false));
    }

    @Test
    void storesTemplateForCustomFormat() throws Exception {
        long p = createProject("Cfg CustomOk");

        mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"c","format":"CUSTOM","targetPath":"config/x.env",
                     "template":"A={{a.b}}","enabled":true,"sort":0}
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.template").value("A={{a.b}}"));
    }

    @Test
    void switchingFromCustomToEnvClearsTemplate() throws Exception {
        long p = createProject("Cfg Downgrade");
        String body = mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"c","format":"CUSTOM","targetPath":"config/x.env",
                     "template":"A={{a.b}}","enabled":true,"sort":0}
                    """))
            .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));

        mvc.perform(put("/api/projects/" + p + "/config-outputs/" + id)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"c","format":"ENV","targetPath":".env","enabled":true,"sort":0}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.template").doesNotExist());
    }

    @Test
    void duplicateNameIs409Not500() throws Exception {
        long p = createProject("Cfg Dup");
        mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"same","format":"ENV","targetPath":".env","enabled":true,"sort":0}
                    """))
            .andExpect(status().isCreated());

        mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"same","format":"ENV","targetPath":".env2","enabled":true,"sort":1}
                    """))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("CONFIG_OUTPUT_NAME_TAKEN"));
    }

    @Test
    void deletesOutputWith204() throws Exception {
        long p = createProject("Cfg Delete");
        String body = mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"d","format":"ENV","targetPath":".env","enabled":true,"sort":0}
                    """))
            .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));

        mvc.perform(delete("/api/projects/" + p + "/config-outputs/" + id))
            .andExpect(status().isNoContent());
    }

    @Test
    void missingProjectIs404() throws Exception {
        mvc.perform(get("/api/projects/999/config-outputs"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("PROJECT_NOT_FOUND"));
    }

    @Test
    void ordersBySortThenId() throws Exception {
        long p = createProject("Cfg Order");
        for (String[] row : new String[][] {{"b", "2"}, {"a", "1"}, {"c", "0"}}) {
            mvc.perform(post("/api/projects/" + p + "/config-outputs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"name":"%s","format":"ENV","targetPath":".env-%s","enabled":true,"sort":%s}
                        """.formatted(row[0], row[0], row[1])))
                .andExpect(status().isCreated());
        }

        mvc.perform(get("/api/projects/" + p + "/config-outputs"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].name").value("c"))
            .andExpect(jsonPath("$[1].name").value("a"))
            .andExpect(jsonPath("$[2].name").value("b"));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=ConfigOutputControllerIT`
Expected: 编译失败

- [ ] **Step 3: 写枚举、实体、仓库**

`ConfigAnchor.java`：

```java
package com.local.cicd.config;

public enum ConfigAnchor {
    BUILD, DEPLOY
}
```

`ConfigOutput.java`：

```java
package com.local.cicd.config;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "config_output")
@Getter
@Setter
@NoArgsConstructor
public class ConfigOutput {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long projectId;

    @Column(nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ConfigFormat format;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ConfigAnchor anchor;

    @Column(nullable = false, length = 300)
    private String targetPath;

    @Column(columnDefinition = "TEXT")
    private String template;

    @Column(nullable = false)
    private Boolean enabled;

    @Column(name = "sort_order", nullable = false)
    private Integer sort;
}
```

`ConfigOutputRepository.java`：

```java
package com.local.cicd.config;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConfigOutputRepository extends JpaRepository<ConfigOutput, Long> {

    List<ConfigOutput> findByProjectIdOrderBySortAscIdAsc(Long projectId);

    List<ConfigOutput> findByProjectIdAndEnabledTrueAndAnchorOrderBySortAscIdAsc(
        Long projectId, ConfigAnchor anchor);

    Optional<ConfigOutput> findByIdAndProjectId(Long id, Long projectId);

    boolean existsByProjectIdAndName(Long projectId, String name);

    boolean existsByProjectIdAndNameAndIdNot(Long projectId, String name, Long id);
}
```

- [ ] **Step 4: 写 DTO**

`dto/ConfigOutputRequest.java`：

```java
package com.local.cicd.config.dto;

import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ConfigOutputRequest(
    @NotBlank @Size(max = 100) String name,
    @NotNull ConfigFormat format,
    ConfigAnchor anchor,
    @NotBlank @Size(max = 300) String targetPath,
    String template,
    @NotNull Boolean enabled,
    @NotNull Integer sort
) {
}
```

`dto/ConfigOutputResponse.java`：

```java
package com.local.cicd.config.dto;

import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigFormat;
import com.local.cicd.config.ConfigOutput;

public record ConfigOutputResponse(
    Long id, String name, ConfigFormat format, ConfigAnchor anchor,
    String targetPath, String template, Boolean enabled, Integer sort
) {
    public static ConfigOutputResponse from(ConfigOutput o) {
        return new ConfigOutputResponse(o.getId(), o.getName(), o.getFormat(), o.getAnchor(),
            o.getTargetPath(), o.getTemplate(), o.getEnabled(), o.getSort());
    }
}
```

- [ ] **Step 5: 写服务与控制器**

`ConfigOutputService.java`：

```java
package com.local.cicd.config;

import com.local.cicd.common.ApiException;
import com.local.cicd.common.PathGuard;
import com.local.cicd.config.dto.ConfigOutputRequest;
import com.local.cicd.project.ProjectService;
import java.nio.file.Path;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConfigOutputService {

    private final ConfigOutputRepository repository;
    private final ProjectService projectService;

    public ConfigOutputService(ConfigOutputRepository repository, ProjectService projectService) {
        this.repository = repository;
        this.projectService = projectService;
    }

    @Transactional(readOnly = true)
    public List<ConfigOutput> list(long projectId) {
        projectService.get(projectId);
        return repository.findByProjectIdOrderBySortAscIdAsc(projectId);
    }

    @Transactional(readOnly = true)
    public List<ConfigOutput> enabledFor(long projectId, ConfigAnchor anchor) {
        return repository.findByProjectIdAndEnabledTrueAndAnchorOrderBySortAscIdAsc(
            projectId, anchor);
    }

    @Transactional
    public ConfigOutput create(long projectId, ConfigOutputRequest request) {
        projectService.get(projectId);
        if (repository.existsByProjectIdAndName(projectId, request.name())) {
            throw ApiException.conflict("CONFIG_OUTPUT_NAME_TAKEN",
                "配置输出名称已存在: " + request.name());
        }
        ConfigOutput output = new ConfigOutput();
        output.setProjectId(projectId);
        apply(output, request);
        return repository.save(output);
    }

    @Transactional
    public ConfigOutput update(long projectId, long id, ConfigOutputRequest request) {
        projectService.get(projectId);
        ConfigOutput output = repository.findByIdAndProjectId(id, projectId)
            .orElseThrow(() -> ApiException.notFound("CONFIG_OUTPUT_NOT_FOUND",
                "配置输出不存在: " + id));
        if (repository.existsByProjectIdAndNameAndIdNot(projectId, request.name(), id)) {
            throw ApiException.conflict("CONFIG_OUTPUT_NAME_TAKEN",
                "配置输出名称已存在: " + request.name());
        }
        apply(output, request);
        return repository.save(output);
    }

    @Transactional
    public void delete(long projectId, long id) {
        projectService.get(projectId);
        ConfigOutput output = repository.findByIdAndProjectId(id, projectId)
            .orElseThrow(() -> ApiException.notFound("CONFIG_OUTPUT_NOT_FOUND",
                "配置输出不存在: " + id));
        repository.delete(output);
    }

    private void apply(ConfigOutput output, ConfigOutputRequest request) {
        PathGuard.resolveInside(Path.of("."), request.targetPath());

        if (request.format() == ConfigFormat.CUSTOM
            && (request.template() == null || request.template().isBlank())) {
            throw ApiException.badRequest("TEMPLATE_REQUIRED", "CUSTOM 格式必须提供 template");
        }

        output.setName(request.name());
        output.setFormat(request.format());
        output.setAnchor(request.anchor() == null ? ConfigAnchor.DEPLOY : request.anchor());
        output.setTargetPath(request.targetPath());
        output.setTemplate(request.format() == ConfigFormat.CUSTOM ? request.template() : null);
        output.setEnabled(request.enabled());
        output.setSort(request.sort());
    }
}
```

`ConfigOutputController.java`：

```java
package com.local.cicd.config;

import com.local.cicd.config.dto.ConfigOutputRequest;
import com.local.cicd.config.dto.ConfigOutputResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/config-outputs")
public class ConfigOutputController {

    private final ConfigOutputService service;

    public ConfigOutputController(ConfigOutputService service) {
        this.service = service;
    }

    @GetMapping
    public List<ConfigOutputResponse> list(@PathVariable long projectId) {
        return service.list(projectId).stream().map(ConfigOutputResponse::from).toList();
    }

    @PostMapping
    public ResponseEntity<ConfigOutputResponse> create(
            @PathVariable long projectId,
            @Valid @RequestBody ConfigOutputRequest request) {
        ConfigOutput created = service.create(projectId, request);
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(ConfigOutputResponse.from(created));
    }

    @PutMapping("/{id}")
    public ConfigOutputResponse update(@PathVariable long projectId,
                                       @PathVariable long id,
                                       @Valid @RequestBody ConfigOutputRequest request) {
        return ConfigOutputResponse.from(service.update(projectId, id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long projectId, @PathVariable long id) {
        service.delete(projectId, id);
        return ResponseEntity.noContent().build();
    }
}
```

- [ ] **Step 6: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=ConfigOutputControllerIT`
Expected: PASS（11 个用例）

- [ ] **Step 7: Commit**

```bash
git add backend/src/main/java/com/local/cicd/config backend/src/test/java/com/local/cicd/config
git commit -m "feat: 配置输出 CRUD 与格式校验"
```

---

### Task 11: 解析预览接口

**Files:**
- Create: `backend/src/main/java/com/local/cicd/config/ConfigPreviewService.java`
- Create: `backend/src/main/java/com/local/cicd/config/PreviewController.java`
- Create: `backend/src/main/java/com/local/cicd/config/dto/PreviewResponse.java`
- Create: `backend/src/main/java/com/local/cicd/config/dto/PreviewFile.java`
- Test: `backend/src/test/java/com/local/cicd/config/PreviewControllerIT.java`

**Interfaces:**
- Consumes: `ProjectService`、`ProjectSettingsResolver`、`VariableService.loadForRender`、`ConfigOutputService.enabledFor`、`RendererRegistry`、`RegistryRepository`
- Produces:
  - `GET /api/projects/{id}/preview` → `PreviewResponse(slug, settings, variables, files)`
  - `PreviewFile(name, format, anchor, targetPath, content)`
  - 预览中 `isSecret=true` 的变量值渲染为 `********`

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class PreviewControllerIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    private long createProject(String name) throws Exception {
        String body = mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"%s","repoUrl":"https://example.com/%s.git"}
                    """.formatted(name, name)))
            .andReturn().getResponse().getContentAsString();
        return Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));
    }

    @Test
    void rendersEnvAndYmlWithSecretsMasked() throws Exception {
        long p = createProject("Preview App");

        mvc.perform(post("/api/projects/" + p + "/variables")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"key":"spring.datasource.password","value":"real-secret","isSecret":true}
                """)).andExpect(status().isOk());
        mvc.perform(post("/api/projects/" + p + "/variables")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"key":"spring.datasource.url","value":"jdbc:mysql://db/x","isSecret":false}
                """)).andExpect(status().isOk());

        mvc.perform(post("/api/projects/" + p + "/config-outputs")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"name":"env","format":"ENV","targetPath":".env","enabled":true,"sort":0}
                """)).andExpect(status().isCreated());
        mvc.perform(post("/api/projects/" + p + "/config-outputs")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"name":"yml","format":"YML","targetPath":"config/application-prod.yml",
                 "enabled":true,"sort":1}
                """)).andExpect(status().isCreated());

        String body = mvc.perform(get("/api/projects/" + p + "/preview"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.slug").value("preview-app"))
            .andExpect(jsonPath("$.settings.imageRepo").value("preview-app"))
            .andExpect(jsonPath("$.files.length()").value(2))
            .andExpect(jsonPath("$.files[0].content",
                containsString("SPRING_DATASOURCE_PASSWORD=\"********\"")))
            .andExpect(jsonPath("$.files[0].content", not(containsString("real-secret"))))
            .andReturn().getResponse().getContentAsString();

        org.assertj.core.api.Assertions.assertThat(body).doesNotContain("real-secret");
    }

    @Test
    void skipsDisabledOutputs() throws Exception {
        long p = createProject("Preview Disabled");
        mvc.perform(post("/api/projects/" + p + "/config-outputs")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"name":"off","format":"ENV","targetPath":".env","enabled":false,"sort":0}
                """)).andExpect(status().isCreated());

        mvc.perform(get("/api/projects/" + p + "/preview"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.files.length()").value(0));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=PreviewControllerIT`
Expected: 404

- [ ] **Step 3: 写 DTO**

`dto/PreviewFile.java`：

```java
package com.local.cicd.config.dto;

import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigFormat;

public record PreviewFile(String name, ConfigFormat format, ConfigAnchor anchor,
                          String targetPath, String content) {
}
```

`dto/PreviewResponse.java`：

```java
package com.local.cicd.config.dto;

import com.local.cicd.project.ResolvedProjectSettings;
import java.util.List;
import java.util.Map;

public record PreviewResponse(
    String slug,
    ResolvedProjectSettings settings,
    List<Map<String, Object>> variables,
    List<PreviewFile> files
) {
}
```

- [ ] **Step 4: 写预览服务**

```java
package com.local.cicd.config;

import com.local.cicd.common.Masker;
import com.local.cicd.config.dto.PreviewFile;
import com.local.cicd.config.dto.PreviewResponse;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.registry.Registry;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.registry.RegistryView;
import com.local.cicd.variable.RenderedVariable;
import com.local.cicd.variable.VariableService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConfigPreviewService {

    private final ProjectService projectService;
    private final ProjectSettingsResolver resolver;
    private final VariableService variableService;
    private final ConfigOutputService configOutputService;
    private final RendererRegistry rendererRegistry;
    private final RegistryRepository registryRepository;

    public ConfigPreviewService(ProjectService projectService,
                                ProjectSettingsResolver resolver,
                                VariableService variableService,
                                ConfigOutputService configOutputService,
                                RendererRegistry rendererRegistry,
                                RegistryRepository registryRepository) {
        this.projectService = projectService;
        this.resolver = resolver;
        this.variableService = variableService;
        this.configOutputService = configOutputService;
        this.rendererRegistry = rendererRegistry;
        this.registryRepository = registryRepository;
    }

    @Transactional(readOnly = true)
    public PreviewResponse preview(long projectId) {
        Project project = projectService.get(projectId);
        RegistryView registryView = null;
        if (project.getRegistryId() != null) {
            registryView = registryRepository.findById(project.getRegistryId())
                .map(r -> new RegistryView(r.getHost(), r.getNamespace()))
                .orElse(null);
        }
        ResolvedProjectSettings settings = resolver.resolve(project, registryView);

        List<RenderedVariable> variables = variableService.loadForRender(projectId);
        List<RenderedVariable> masked = variables.stream()
            .map(v -> v.secret()
                ? new RenderedVariable(v.key(), Masker.mask(v.value()), true)
                : v)
            .toList();

        List<PreviewFile> files = configOutputService
            .enabledFor(projectId, ConfigAnchor.DEPLOY).stream()
            .map(o -> new PreviewFile(
                o.getName(),
                o.getFormat(),
                o.getAnchor(),
                o.getTargetPath(),
                rendererRegistry.rendererFor(o.getFormat()).render(o.getTemplate(), masked)))
            .toList();

        List<Map<String, Object>> variableView = masked.stream()
            .map(v -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("key", v.key());
                m.put("value", v.value());
                m.put("secret", v.secret());
                return m;
            })
            .toList();

        return new PreviewResponse(settings.slug(), settings, variableView, files);
    }
}
```

注意：预览只展示 `DEPLOY` 锚点文件；`BUILD` 锚点文件在 M2 的执行上下文里展示，这里不列。

- [ ] **Step 5: 写控制器**

```java
package com.local.cicd.config;

import com.local.cicd.config.dto.PreviewResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/preview")
public class PreviewController {

    private final ConfigPreviewService service;

    public PreviewController(ConfigPreviewService service) {
        this.service = service;
    }

    @GetMapping
    public PreviewResponse preview(@PathVariable long projectId) {
        return service.preview(projectId);
    }
}
```

- [ ] **Step 6: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=PreviewControllerIT`
Expected: PASS（2 个用例）

- [ ] **Step 7: Commit**

```bash
git add backend/src/main/java/com/local/cicd/config backend/src/test/java/com/local/cicd/config
git commit -m "feat: 解析预览接口（敏感值脱敏）"
```

---

### Task 12: 凭证与镜像仓库

**Files:**
- Create: `backend/src/main/java/com/local/cicd/registry/CredentialType.java`
- Create: `backend/src/main/java/com/local/cicd/registry/Credential.java`
- Create: `backend/src/main/java/com/local/cicd/registry/CredentialRepository.java`
- Create: `backend/src/main/java/com/local/cicd/registry/CredentialService.java`
- Create: `backend/src/main/java/com/local/cicd/registry/CredentialController.java`
- Create: `backend/src/main/java/com/local/cicd/registry/dto/CredentialRequest.java`
- Create: `backend/src/main/java/com/local/cicd/registry/dto/CredentialResponse.java`
- Create: `backend/src/main/java/com/local/cicd/registry/Registry.java`
- Create: `backend/src/main/java/com/local/cicd/registry/RegistryRepository.java`
- Create: `backend/src/main/java/com/local/cicd/registry/RegistryService.java`
- Create: `backend/src/main/java/com/local/cicd/registry/RegistryController.java`
- Create: `backend/src/main/java/com/local/cicd/registry/dto/RegistryRequest.java`
- Create: `backend/src/main/java/com/local/cicd/registry/dto/RegistryResponse.java`
- Test: `backend/src/test/java/com/local/cicd/registry/CredentialRegistryIT.java`

**Interfaces:**
- Produces:
  - `CredentialType { SSH_KEY, HTTPS_TOKEN }`
  - `CredentialService.list() / create / update / delete / loadSecret(long) : String`
  - `RegistryService.list() / create / update / delete / findView(long) : RegistryView`
  - `RegistryRepository extends JpaRepository<Registry, Long>`
  - REST：`/api/credentials`、`/api/registries`（GET/POST/PUT/DELETE）
  - 响应中 secret 字段恒为 null，只回 `hasSecret`

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

class CredentialRegistryIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void storesCredentialSecretEncryptedAndNeverReturnsIt() throws Exception {
        mvc.perform(post("/api/credentials").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"deploy-key","type":"SSH_KEY","username":"git","secret":"PRIVATE-KEY-DATA"}
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.hasSecret").value(true))
            .andExpect(jsonPath("$.secret").doesNotExist());

        String raw = jdbc.queryForObject(
            "select secret_enc from git_credential where name = ?", String.class, "deploy-key");
        assertThat(raw).startsWith("v1:").doesNotContain("PRIVATE-KEY-DATA");
    }

    @Test
    void storesRegistryPasswordEncrypted() throws Exception {
        mvc.perform(post("/api/registries").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"aliyun","host":"registry.cn-hangzhou.aliyuncs.com",
                     "namespace":"team","username":"robot","password":"REG-PASS"}
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.hasPassword").value(true));

        String raw = jdbc.queryForObject(
            "select password_enc from registry where name = ?", String.class, "aliyun");
        assertThat(raw).startsWith("v1:").doesNotContain("REG-PASS");
    }

    @Test
    void listsWithoutSecrets() throws Exception {
        mvc.perform(post("/api/registries").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"local","host":"registry.local","username":"u","password":"p"}
                    """)).andExpect(status().isCreated());

        mvc.perform(get("/api/registries"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].password").doesNotExist())
            .andExpect(jsonPath("$[0].hasPassword").value(true));
    }

    @Test
    void rejectsUnknownCredentialType() throws Exception {
        mvc.perform(post("/api/credentials").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"bad","type":"NOPE","secret":"x"}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("MALFORMED_JSON"));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=CredentialRegistryIT`
Expected: 编译失败

- [ ] **Step 3: 写实体与仓库**

`CredentialType.java`：

```java
package com.local.cicd.registry;

public enum CredentialType {
    SSH_KEY, HTTPS_TOKEN
}
```

`Credential.java`：

```java
package com.local.cicd.registry;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "git_credential")
@Getter
@Setter
@NoArgsConstructor
public class Credential {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CredentialType type;

    @Column(length = 200)
    private String username;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String secretEnc;

    @Column(nullable = false)
    private LocalDateTime createdAt;
}
```

`CredentialRepository.java`：

```java
package com.local.cicd.registry;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CredentialRepository extends JpaRepository<Credential, Long> {
    Optional<Credential> findByName(String name);
}
```

`Registry.java`：

```java
package com.local.cicd.registry;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "registry")
@Getter
@Setter
@NoArgsConstructor
public class Registry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 300)
    private String host;

    @Column(length = 200)
    private String namespace;

    @Column(nullable = false, length = 200)
    private String username;

    @Column(nullable = false, length = 2000)
    private String passwordEnc;

    @Column(nullable = false)
    private LocalDateTime createdAt;
}
```

`RegistryRepository.java`：

```java
package com.local.cicd.registry;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RegistryRepository extends JpaRepository<Registry, Long> {
}
```

- [ ] **Step 4: 写 DTO**

`dto/CredentialRequest.java`：

```java
package com.local.cicd.registry.dto;

import com.local.cicd.registry.CredentialType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CredentialRequest(
    @NotBlank @Size(max = 100) String name,
    @NotNull CredentialType type,
    @Size(max = 200) String username,
    @NotBlank String secret
) {
}
```

`dto/CredentialResponse.java`：

```java
package com.local.cicd.registry.dto;

import com.local.cicd.registry.Credential;
import com.local.cicd.registry.CredentialType;

public record CredentialResponse(Long id, String name, CredentialType type,
                                 String username, boolean hasSecret) {

    public static CredentialResponse from(Credential c) {
        return new CredentialResponse(c.getId(), c.getName(), c.getType(), c.getUsername(),
            c.getSecretEnc() != null && !c.getSecretEnc().isBlank());
    }
}
```

`dto/RegistryRequest.java`：

```java
package com.local.cicd.registry.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegistryRequest(
    @NotBlank @Size(max = 100) String name,
    @NotBlank @Size(max = 300) String host,
    @Size(max = 200) String namespace,
    @NotBlank @Size(max = 200) String username,
    @NotBlank String password
) {
}
```

`dto/RegistryResponse.java`：

```java
package com.local.cicd.registry.dto;

import com.local.cicd.registry.Registry;

public record RegistryResponse(Long id, String name, String host, String namespace,
                               String username, boolean hasPassword) {

    public static RegistryResponse from(Registry r) {
        return new RegistryResponse(r.getId(), r.getName(), r.getHost(), r.getNamespace(),
            r.getUsername(), r.getPasswordEnc() != null && !r.getPasswordEnc().isBlank());
    }
}
```

- [ ] **Step 5: 写服务与控制器**

`CredentialService.java`：

```java
package com.local.cicd.registry;

import com.local.cicd.common.ApiException;
import com.local.cicd.common.SecretCipher;
import com.local.cicd.registry.dto.CredentialRequest;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CredentialService {

    private final CredentialRepository repository;
    private final SecretCipher cipher;

    public CredentialService(CredentialRepository repository, SecretCipher cipher) {
        this.repository = repository;
        this.cipher = cipher;
    }

    @Transactional(readOnly = true)
    public List<Credential> list() {
        return repository.findAll();
    }

    @Transactional(readOnly = true)
    public String loadSecret(long id) {
        return cipher.decrypt(get(id).getSecretEnc());
    }

    @Transactional
    public Credential create(CredentialRequest request) {
        Credential c = new Credential();
        c.setCreatedAt(LocalDateTime.now());
        apply(c, request);
        return repository.save(c);
    }

    @Transactional
    public Credential update(long id, CredentialRequest request) {
        Credential c = get(id);
        apply(c, request);
        return repository.save(c);
    }

    @Transactional
    public void delete(long id) {
        repository.delete(get(id));
    }

    private Credential get(long id) {
        return repository.findById(id)
            .orElseThrow(() -> ApiException.notFound("CREDENTIAL_NOT_FOUND",
                "Git 凭证不存在: " + id));
    }

    private void apply(Credential c, CredentialRequest request) {
        c.setName(request.name());
        c.setType(request.type());
        c.setUsername(request.username());
        c.setSecretEnc(cipher.encrypt(request.secret()));
    }
}
```

`CredentialController.java`：

```java
package com.local.cicd.registry;

import com.local.cicd.registry.dto.CredentialRequest;
import com.local.cicd.registry.dto.CredentialResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/credentials")
public class CredentialController {

    private final CredentialService service;

    public CredentialController(CredentialService service) {
        this.service = service;
    }

    @GetMapping
    public List<CredentialResponse> list() {
        return service.list().stream().map(CredentialResponse::from).toList();
    }

    @PostMapping
    public ResponseEntity<CredentialResponse> create(@Valid @RequestBody CredentialRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(CredentialResponse.from(service.create(request)));
    }

    @PutMapping("/{id}")
    public CredentialResponse update(@PathVariable long id,
                                     @Valid @RequestBody CredentialRequest request) {
        return CredentialResponse.from(service.update(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
```

`RegistryService.java`：

```java
package com.local.cicd.registry;

import com.local.cicd.common.ApiException;
import com.local.cicd.common.SecretCipher;
import com.local.cicd.registry.dto.RegistryRequest;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RegistryService {

    private final RegistryRepository repository;
    private final SecretCipher cipher;

    public RegistryService(RegistryRepository repository, SecretCipher cipher) {
        this.repository = repository;
        this.cipher = cipher;
    }

    @Transactional(readOnly = true)
    public List<Registry> list() {
        return repository.findAll();
    }

    @Transactional(readOnly = true)
    public RegistryView findView(long id) {
        Registry r = get(id);
        return new RegistryView(r.getHost(), r.getNamespace());
    }

    @Transactional(readOnly = true)
    public String loadPassword(long id) {
        return cipher.decrypt(get(id).getPasswordEnc());
    }

    @Transactional
    public Registry create(RegistryRequest request) {
        Registry r = new Registry();
        r.setCreatedAt(LocalDateTime.now());
        apply(r, request);
        return repository.save(r);
    }

    @Transactional
    public Registry update(long id, RegistryRequest request) {
        Registry r = get(id);
        apply(r, request);
        return repository.save(r);
    }

    @Transactional
    public void delete(long id) {
        repository.delete(get(id));
    }

    private Registry get(long id) {
        return repository.findById(id)
            .orElseThrow(() -> ApiException.notFound("REGISTRY_NOT_FOUND",
                "镜像仓库不存在: " + id));
    }

    private void apply(Registry r, RegistryRequest request) {
        r.setName(request.name());
        r.setHost(request.host());
        r.setNamespace(request.namespace());
        r.setUsername(request.username());
        r.setPasswordEnc(cipher.encrypt(request.password()));
    }
}
```

`RegistryController.java`：

```java
package com.local.cicd.registry;

import com.local.cicd.registry.dto.RegistryRequest;
import com.local.cicd.registry.dto.RegistryResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/registries")
public class RegistryController {

    private final RegistryService service;

    public RegistryController(RegistryService service) {
        this.service = service;
    }

    @GetMapping
    public List<RegistryResponse> list() {
        return service.list().stream().map(RegistryResponse::from).toList();
    }

    @PostMapping
    public ResponseEntity<RegistryResponse> create(@Valid @RequestBody RegistryRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(RegistryResponse.from(service.create(request)));
    }

    @PutMapping("/{id}")
    public RegistryResponse update(@PathVariable long id,
                                   @Valid @RequestBody RegistryRequest request) {
        return RegistryResponse.from(service.update(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
```

- [ ] **Step 6: 确认 `MALFORMED_JSON` 已由 Task 4 提供**

`GlobalExceptionHandler` 在 Task 4 已经处理了 `HttpMessageNotReadableException`（返回 400 `MALFORMED_JSON`）。**本步骤不要重复添加处理器**——新增同名方法会导致编译失败。只需确认该处理器存在，然后直接进入 Step 7。

- [ ] **Step 7: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=CredentialRegistryIT`
Expected: PASS（4 个用例）

- [ ] **Step 8: Commit**

```bash
git add backend/src/main/java/com/local/cicd/registry backend/src/main/java/com/local/cicd/common backend/src/test/java/com/local/cicd/registry
git commit -m "feat: Git 凭证与镜像仓库配置"
```

---

### Task 13: 全量回归、可复现 demo 与收尾

**Files:**
- Modify: `AGENTS.md`（补"如何跑测试/启动"小节）
- Modify: `README.md`（Create：启动说明）
- Create: `demo/m1-demo.ps1`
- Create: `docs/demo/m1-walkthrough.md`

**Interfaces:**
- Consumes: 前 12 个任务的全部产物
- Produces: 可复现的启动、测试与 demo 步骤

- [ ] **Step 1: 跑全量测试**

Run: `cd backend && ./mvnw -q test`
Expected: 全部 PASS，无 skipped（H2 内存库，不需要 Docker）

- [ ] **Step 2: 写可复现 demo 脚本**

`demo/m1-demo.ps1` 必须做到：

1. 设 `JAVA_HOME` 指向 JDK 17、`CICD_SECRET_KEY` 为测试密钥
2. 在 `backend` 下后台启动 `mvnw spring-boot:run --server.port=18080`，轮询 `/api/projects` 直到端口就绪（最多 60 秒）
3. 依次调用：创建项目（中文名，验证 slug）→ 写 3 个变量（其中 `spring.datasource.password` 敏感）→ 写 2 个配置输出（`.env` 与 `config/application-prod.yml`）→ 调预览
4. 用 `ConvertTo-Json -Depth 10` 打印预览响应，并以人类可读形式打印每个文件的 `targetPath` 与 `content`
5. `finally` 里按端口找到 java 进程并结束，确保不残留

注意：PowerShell 5.1 向原生程序传含双引号的 JSON 会被吃掉，**必须**把 body 写入临时文件后用 `curl.exe --data-binary "@file"`。

- [ ] **Step 3: 实跑 demo 并记录输出**

Run: `powershell -ExecutionPolicy Bypass -File demo/m1-demo.ps1`
Expected: 输出包含 `slug=商店-api`（或按 `Slug` 规则归一后的中文 slug）、三个变量的 `hasValue`、两个文件内容；敏感值显示为 `"********"`（env）与 `'********'`（yml），响应中不含明文。

把这次真实输出贴进 `docs/demo/m1-walkthrough.md`，不要手写"预期输出"。

- [ ] **Step 4: 写 `README.md`**

```markdown
# cicd

自托管 Java/Maven CI/CD 平台。设计见 `docs/superpowers/specs/2026-12-01-cicd-platform-design.md`，
契约见 `AGENTS.md`。

## 本地启动

1. 生成密钥（32 字节 base64），设为 `CICD_SECRET_KEY`
2. `cd backend && ./mvnw spring-boot:run`（Windows 用 `mvnw.cmd`）

开发默认用 H2 内存库，启动即建表、进程退出即清空。切生产时设 `SPRING_PROFILES_ACTIVE=prod` 并提供 `SPRING_DATASOURCE_*`。

## 测试

`cd backend && ./mvnw test`（H2 内存库，不需要 Docker）

## Demo

`powershell -ExecutionPolicy Bypass -File demo/m1-demo.ps1`

## 当前进度

M1 配置域已完成（项目/变量/配置输出/凭证/镜像仓库 + 渲染 + 解析预览）。
```

- [ ] **Step 5: 更新 `AGENTS.md` 命令小节**

在末尾追加：

```markdown
## 命令

- 全量测试：`cd backend && ./mvnw test`（H2 内存库，不需要 Docker）
- 单个测试类：`cd backend && ./mvnw test -Dtest=SecretCipherTest`
- 启动：`CICD_SECRET_KEY=<32字节base64> ./mvnw spring-boot:run`（默认 H2，重启即清空）
- 生产启动：`SPRING_PROFILES_ACTIVE=prod` + `SPRING_DATASOURCE_*`（MySQL）
- Demo：`powershell -ExecutionPolicy Bypass -File demo/m1-demo.ps1`
- Windows 下 `./mvnw` 写作 `mvnw.cmd`
```

- [ ] **Step 6: Commit**

```bash
git add README.md AGENTS.md demo docs/demo
git commit -m "docs: 补启动、测试与 M1 demo"
```

---
## 验收清单

- [ ] `./mvnw test` 全绿
- [ ] 可以创建项目，slug 自动去重
- [ ] 变量的敏感值在 DB 中为密文，在接口响应中不出现
- [ ] 四种格式（ENV/PROPERTIES/YML/CUSTOM）渲染结果符合断言
- [ ] `CUSTOM` 缺模板报 400 `TEMPLATE_REQUIRED`
- [ ] `targetPath` 含 `..` 报 400 `INVALID_PATH`
- [ ] `/preview` 输出中不含任何敏感明文
- [ ] 凭证与 registry 密码加密入库
- [ ] 所有可空字段在响应中表现为 `null`/缺省，未被悄悄填成默认值
