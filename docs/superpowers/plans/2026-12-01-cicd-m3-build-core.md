# M3 构建内核 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让平台真正能跑一次构建：建单 → 排队 → 拉代码 → Maven 打包 → 打 tag，全过程有状态机、有并发控制、有文件日志、有 SSE 实时推送，并且 CLONE/BUILD/TAG 三个阶段的失败能精确归因到阶段与退出码。

**Architecture:** `build` 包持有状态机、生命周期、调度与 HTTP 入口；`pipeline` 包只做阶段编排（`Stage` + `BuildContext` + `PipelineRunner`），阶段实现放在 `pipeline.stage`；`log` 能力放在 `build.log`，脱敏在写入文件之前完成。数据库是唯一账本（`build`/`build_stage`），日志只落文件，SSE 只 tail 文件。M3 只落地 CLONE/BUILD/TAG，IMAGE/PUSH/PREPARE/DEPLOY 由 M4/M5 补上；未注册的阶段默认**直接失败**（`cicd.pipeline.allow-missing-stages=false`），只有测试 profile 打开该开关时才记为 `SKIPPED`，避免生产环境漏注册 Bean 却"构建成功"。

**Tech Stack:** 承接 M1/M2（Java 17、Spring Boot 3.3.5、Spring Data JPA、Flyway、MySQL 8、JUnit 5、AssertJ、MockMvc、Testcontainers 可选）；本阶段不新增第三方依赖，SSE 用 Spring MVC `SseEmitter`，进程取消复用 M2 的 `ProcessCommandRunner`。

## Global Constraints

承接 M1/M2 的全部约束，并新增：

- **Windows 开发 / Linux 部署**。M3 的每一行实现都不得假设平台：路径用 `Path`，换行用 `writer.newLine()`，shell 只在「用户显式填写的自定义构建命令」这一处出现，且由 `ShellCommand` 按平台选择 `cmd.exe /c` 或 `sh -c`。
- **本机没有安装 Docker**。M3 的所有测试都不得依赖 Docker：集成测试的数据库走「环境变量指定本机 MySQL 8」或「Testcontainers」二选一（任务 1），进程测试只使用 `git`、`cmd.exe`/`sh` 这类系统自带可执行文件，`mvn` 一律用假的 `CommandRunner` 替身，不真的跑 Maven。
- **`mvn` 不在 PATH 上**。`CICD_TOOLS_MVN` 必须可配置（M2 已提供 `CommandResolver`），M3 的 `MavenBuildStage` 通过 `CommandResolver.mvn()` 取可执行文件名，禁止直接写 `"mvn"`。
- 阶段顺序固定，`StageType` 的枚举顺序**就是**执行顺序，运行时不得重排、不得跳过中间阶段而不落库。
- **未注册阶段默认失败**：`StageRegistry` 查不到某阶段时，除非 `cicd.pipeline.allow-missing-stages=true`（仅测试 profile 使用），否则该阶段记 `FAILED`、构建 `FAILED`。生产环境漏注册 Bean 必须暴露，不能静默成功。
- 构建日志只写文件，**禁止逐行 insert MySQL**。`build.log_path` 只存路径。
- 脱敏在日志 sink 层完成（写文件之前），SSE、下载、日志文件三处看到的是同一份已脱敏内容。
- 时区只能从 `CicdProperties.tagZone()` 取，代码里不允许再出现 `Asia/Shanghai` 字面量（`ReleaseTagWorkflow` 也要改）。
- 长命令执行期间不得持有数据库事务：状态更新走 `BuildService` 的短事务方法，阶段内部不碰 `EntityManager`。
- 所有时间字段用 `LocalDateTime`；`duration_ms` 由服务层计算后写库，不接受前端传入。
- 命名与签名以 `docs/superpowers/plans/_shared-contract.md` 为准，本计划不得改动其中已给出的接口、枚举顺序与 REST 形状。

---

## 文件结构

```
backend/src/main/java/com/local/cicd/
  common/
    CicdProperties.java                    （改）八字段 record
  exec/
    CommandRunner.java                     （改）新增 runKey 版本与 cancel
    ProcessCommandRunner.java              （改）进程登记表、批量文件包装
    ShellCommand.java                      （新）自定义命令的平台 shell 包装
    CommandLineTokenizer.java              （新）默认构建命令切 argv
  build/
    BuildStatus.java                       （新）
    TriggerType.java                       （新）
    StageType.java                         （新）
    StageStatus.java                       （新）
    Build.java / BuildRepository.java      （新）
    BuildStage.java / BuildStageRepository.java（新）
    DeployRecord.java / DeployRecordRepository.java（新）
    WebhookDelivery.java / WebhookDeliveryRepository.java（新）
    BuildService.java                      （新）创建/流转/取消/分页/恢复
    BuildRunOptions.java                   （新）本次构建的 tagPush 覆盖
    BuildCancelRegistry.java               （新）取消标志 + runKey 映射
    BuildExecution.java                    （新）上下文 + 日志文件句柄
    BuildContextFactory.java               （新）装配 BuildContext
    EffectiveSettings.java                 （新）全局 + 项目的执行期参数
    EffectiveSettingsFactory.java          （新）
    GitAuthProvider.java                   （新）项目 → GitAuth（解密）
    BuildDispatcher.java                   （新）并发上限、项目互斥、恢复入队
    RetagService.java                      （新）重推 tag
    BuildController.java                   （新）
    BuildStreamController.java             （新）
    BuildStreamService.java                （新）SSE 轮询 + keepalive
    dto/BuildRequest.java                  （新）
    dto/BuildResponse.java                 （新）
    dto/StageResponse.java                 （新）
    dto/RetagResponse.java                 （新）
    log/
      BuildLog.java                        （新）
      BuildLogException.java               （新）
      FileBuildLog.java                    （新）
      SecretMasker.java                    （新）
      SecretMaskerFactory.java             （新）
      BuildLogFactory.java                 （新）
      BuildLogReader.java                  （新）offset 增量读取
  pipeline/
    Stage.java                             （新）
    StageResult.java                       （新）
    StageException.java                    （新）
    BuildContext.java                      （新）
    StageRegistry.java                     （新）
    BuildPipeline.java                     （新）dispatcher 的替换点
    PipelineRunner.java                    （新）
    stage/
      CloneStage.java                      （新）
      MavenBuildStage.java                 （新）
      JarResolver.java                     （新）
      TagStage.java                        （新）
  git/
    GitService.java                        （改）新增 pushTagWithDetails
  pipeline/
    ReleaseTagWorkflow.java                （改）时区改用 CicdProperties
backend/src/main/resources/
  application.yml                          （改）补 8 个配置项
  db/migration/V2__build_runtime.sql       （新）
backend/src/test/java/com/local/cicd/
  support/TestDatabase.java                （新）
  support/AbstractIntegrationTest.java     （改）双数据库
  support/AbstractWebIntegrationTest.java  （新）RANDOM_PORT
  support/TestProperties.java              （新）构造 CicdProperties
  support/RecordingBuildLog.java           （新）内存 BuildLog
  support/TestAwait.java                   （新）轮询等待
  support/SchemaSmokeIT.java               （改）断言 4 张新表
  build/BuildRepositoryIT.java             （新）
  build/BuildServiceIT.java                （新）
  build/BuildDispatcherIT.java             （新）
  build/BuildControllerIT.java             （新）
  build/BuildStreamControllerIT.java       （新）
  build/RetagServiceIT.java                （新）
  build/log/FileBuildLogTest.java          （新）
  build/log/SecretMaskerTest.java          （新）
  build/log/BuildLogReaderTest.java        （新）
  build/log/SecretMaskerFactoryIT.java     （新）
  common/CicdPropertiesTest.java           （新）
  build/EffectiveSettingsTest.java         （新）
  pipeline/PipelineRunnerIT.java           （新）
  pipeline/stage/CloneStageIT.java         （新）
  pipeline/stage/MavenBuildStageTest.java  （新）
  pipeline/stage/JarResolverTest.java      （新）
  pipeline/stage/TagStageIT.java           （新）
  exec/CommandLineTokenizerTest.java       （新）
  exec/ProcessCommandRunnerTest.java       （改）补取消与 .cmd 用例
  common/SecretCipherTest.java             （改）CicdProperties 构造
  git/GitServiceTest.java                  （改）CicdProperties 构造
  git/GitTagTest.java                      （改）CicdProperties 构造
  pipeline/ReleaseTagWorkflowIT.java       （改）CicdProperties 构造
backend/src/test/resources/
  application-test.yml                     （改）补 8 个配置项 + 关调度
```

---

### Task 1: 测试基座改造（双数据库 + TestDatabase）

**Files:**
- Create: `backend/src/test/java/com/local/cicd/support/TestDatabase.java`
- Create: `backend/src/test/java/com/local/cicd/support/AbstractWebIntegrationTest.java`
- Modify: `backend/src/test/java/com/local/cicd/support/AbstractIntegrationTest.java`
- Test: `backend/src/test/java/com/local/cicd/support/TestDatabaseIT.java`

**Interfaces:**
- Consumes: 无
- Produces:
  - `TestDatabase.instance() : TestDatabase`（进程内单例，首次调用决定用外部 MySQL 还是 Testcontainers）
  - `TestDatabase.register(DynamicPropertyRegistry)`（注册 `spring.datasource.url/username/password`）
  - `TestDatabase.truncateAll(JdbcTemplate)`（单连接内关外键后清空业务表，保留 `flyway_schema_history`）
  - `AbstractIntegrationTest`（MockMvc 环境，自带每测试用例清库）
  - `AbstractWebIntegrationTest`（`RANDOM_PORT` 环境，供 SSE 测试）

- [ ] **Step 1: 写测试数据库辅助类**

`TestDatabase.java`：

```java
package com.local.cicd.support;

import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.MySQLContainer;

/**
 * 测试数据库：优先使用环境变量指向的本机 MySQL，缺失时回退 Testcontainers。
 * 两种模式下对外暴露同一组属性，测试类不需要知道用的是哪一种。
 */
public final class TestDatabase {

    private static final Logger log = LoggerFactory.getLogger(TestDatabase.class);

    public static final String ENV_URL = "CICD_TEST_MYSQL_URL";
    public static final String ENV_USERNAME = "CICD_TEST_MYSQL_USERNAME";
    public static final String ENV_PASSWORD = "CICD_TEST_MYSQL_PASSWORD";

    private static final List<String> TABLES = List.of(
        "build_stage", "build", "deploy_record", "webhook_delivery",
        "tag_sequence", "config_output", "project_variable",
        "project", "registry", "git_credential");

    private static TestDatabase instance;

    private final String url;
    private final String username;
    private final String password;
    private final String description;
    private final MySQLContainer<?> container;

    private TestDatabase(String url, String username, String password,
                         String description, MySQLContainer<?> container) {
        this.url = url;
        this.username = username;
        this.password = password;
        this.description = description;
        this.container = container;
    }

    public static synchronized TestDatabase instance() {
        if (instance == null) {
            instance = create();
        }
        return instance;
    }

    private static TestDatabase create() {
        String envUrl = System.getenv(ENV_URL);
        if (envUrl != null && !envUrl.isBlank()) {
            String user = orDefault(System.getenv(ENV_USERNAME), "root");
            String pass = orDefault(System.getenv(ENV_PASSWORD), "");
            log.info("测试数据库：使用环境变量 {} 指向的外部 MySQL", ENV_URL);
            return new TestDatabase(envUrl, user, pass, "external", null);
        }
        MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("cicd_test")
            .withUsername("cicd")
            .withPassword("cicd")
            .withCommand("--character-set-server=utf8mb4",
                "--collation-server=utf8mb4_unicode_ci");
        try {
            mysql.start();
        } catch (RuntimeException e) {
            throw new IllegalStateException("""
                无法准备测试数据库。二选一：
                  1) 设置 CICD_TEST_MYSQL_URL / CICD_TEST_MYSQL_USERNAME / CICD_TEST_MYSQL_PASSWORD
                     指向本机 MySQL 8（建议建 cicd_test 库），见本任务 Step 5；
                  2) 在本机启动 Docker，让 Testcontainers 拉起 mysql:8.0.36。
                """, e);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(mysql::stop, "cicd-testcontainers-stop"));
        log.info("测试数据库：Testcontainers MySQL 已启动 {}", mysql.getJdbcUrl());
        return new TestDatabase(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword(),
            "testcontainers", mysql);
    }

    public void register(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> username);
        registry.add("spring.datasource.password", () -> password);
    }

    public String description() {
        return description;
    }

    public String url() {
        return url;
    }

    public boolean managedByTestcontainers() {
        return container != null;
    }

    /** 清空业务表，保留 flyway 历史；单连接内完成，避免连接池换连接导致外键开关失效。 */
    public static void truncateAll(JdbcTemplate jdbc) {
        List<String> existing = jdbc.queryForList(
                "select table_name from information_schema.tables where table_schema = database()",
                String.class)
            .stream().map(name -> name.toLowerCase(Locale.ROOT)).toList();

        jdbc.execute((ConnectionCallback<Void>) connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET FOREIGN_KEY_CHECKS = 0");
                for (String table : TABLES) {
                    if (existing.contains(table)) {
                        statement.execute("TRUNCATE TABLE " + table);
                    }
                }
                statement.execute("SET FOREIGN_KEY_CHECKS = 1");
            }
            return null;
        });
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
```

- [ ] **Step 2: 改写集成测试基类**

`AbstractIntegrationTest.java`（整体替换 M1 版本，`@Testcontainers` 与 `@ServiceConnection` 不再需要）：

```java
package com.local.cicd.support;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class AbstractIntegrationTest {

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        TestDatabase.instance().register(registry);
    }

    @Autowired
    protected JdbcTemplate jdbc;

    @BeforeEach
    void resetDatabase() {
        TestDatabase.truncateAll(jdbc);
    }
}
```

`AbstractWebIntegrationTest.java`：

```java
package com.local.cicd.support;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public abstract class AbstractWebIntegrationTest {

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        TestDatabase.instance().register(registry);
    }

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcTemplate jdbc;

    @BeforeEach
    void resetDatabase() {
        TestDatabase.truncateAll(jdbc);
    }

    protected String baseUrl() {
        return "http://localhost:" + port;
    }
}
```

- [ ] **Step 3: 写失败测试**

`TestDatabaseIT.java`：

```java
package com.local.cicd.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class TestDatabaseIT extends AbstractIntegrationTest {

    @Test
    void connectsToConfiguredDatabase() {
        assertThat(TestDatabase.instance().url()).isNotBlank();
        assertThat(TestDatabase.instance().description()).isIn("external", "testcontainers");
        assertThat(jdbc.queryForObject("select 1", Integer.class)).isEqualTo(1);
    }

    @Test
    void truncationKeepsFlywayHistory() {
        jdbc.update("""
            insert into project (name, slug, repo_url, created_at, updated_at)
            values (?, ?, ?, ?, ?)
            """, "trunc", "trunc-target", "https://example.com/trunc.git",
            LocalDateTime.now(), LocalDateTime.now());

        TestDatabase.truncateAll(jdbc);

        assertThat(jdbc.queryForObject("select count(*) from project", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from flyway_schema_history", Integer.class))
            .isPositive();
    }
}
```

- [ ] **Step 4: 运行确认**

Run: `cd backend && ./mvnw -q test -Dtest=TestDatabaseIT`

Expected:
- 未设置环境变量且本机有 Docker：PASS（Testcontainers）；
- 未设置环境变量且无 Docker：FAIL，异常信息里出现「无法准备测试数据库」；
- 已设置环境变量：PASS（外部 MySQL）。

- [ ] **Step 5: 无 Docker 时的数据库筹备（写进 README 与这里）**

本机 MySQL 8（服务名常见为 `MySQL80`）上执行一次：

```powershell
mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS cicd_test DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
mysql -u root -p -e "CREATE USER IF NOT EXISTS 'cicd'@'%' IDENTIFIED BY 'cicd'; GRANT ALL PRIVILEGES ON cicd_test.* TO 'cicd'@'%'; FLUSH PRIVILEGES;"
```

当前 PowerShell 会话内注入（`allowPublicKeyRetrieval` 是 MySQL 8 默认认证插件必需的）：

```powershell
$env:CICD_TEST_MYSQL_URL="jdbc:mysql://localhost:3306/cicd_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false"
$env:CICD_TEST_MYSQL_USERNAME="cicd"
$env:CICD_TEST_MYSQL_PASSWORD="cicd"
```

需要长期生效时用 `setx CICD_TEST_MYSQL_URL "..."` 等三条，然后新开终端。

重置测试库（Flyway 校验失败或历史不匹配时）：

```sql
DROP DATABASE cicd_test;
CREATE DATABASE cicd_test DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

- [ ] **Step 6: 跑一遍 M1/M2 全量回归**

Run: `cd backend && ./mvnw -q test`

Expected: 全部 PASS。若某个 M1 用例依赖「上一个用例留下的数据」，改成自带数据——清库是新的默认前提。

- [ ] **Step 7: Commit**

```bash
git add backend/src/test/java/com/local/cicd/support
git commit -m "test: 测试基座支持外部 MySQL 与 Testcontainers 双模式"
```

---

### Task 2: V2 迁移（运行类四张表）

**Files:**
- Create: `backend/src/main/resources/db/migration/V2__build_runtime.sql`
- Modify: `backend/src/test/java/com/local/cicd/support/SchemaSmokeIT.java`

**Interfaces:**
- Consumes: `AbstractIntegrationTest`
- Produces: 表 `build`、`build_stage`、`deploy_record`、`webhook_delivery`
  - `unique(project_id, build_no)`、`unique(project_id, tag_name)`、`unique(build_id, stage)`、`unique(project_id, delivery_id)`

- [ ] **Step 1: 在 schema 冒烟测试里补断言**

把 `SchemaSmokeIT` 改成：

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
    void createsAllTables() {
        List<String> tables = tableNames();

        assertThat(tables).contains(
            "config_output", "git_credential", "project", "project_variable",
            "registry", "tag_sequence", "flyway_schema_history",
            "build", "build_stage", "deploy_record", "webhook_delivery");
    }

    @Test
    void buildTableHasUniquenessConstraints() {
        assertThat(indexNames("build"))
            .contains("uk_build_project_no", "uk_build_project_tag", "idx_build_status");
        assertThat(indexNames("build_stage")).contains("uk_build_stage");
        assertThat(indexNames("webhook_delivery")).contains("uk_webhook_delivery");
    }

    private List<String> tableNames() {
        return jdbc.queryForList(
                "select table_name from information_schema.tables where table_schema = database()",
                String.class)
            .stream().map(String::toLowerCase).toList();
    }

    private List<String> indexNames(String table) {
        return jdbc.queryForList(
            "select index_name from information_schema.statistics "
                + "where table_schema = database() and table_name = ?", String.class, table);
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=SchemaSmokeIT`

Expected: FAIL，`build` 相关断言不满足（表不存在）。

- [ ] **Step 3: 写迁移脚本**

`V2__build_runtime.sql`：

```sql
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
```

两点说明，写代码时不要「优化」掉：

- `tag_name` 可空 + 唯一键：MySQL 允许多个 `NULL`，正好让「排队中还没 tag」的构建共存。
- 不额外加 `created_at`：设计稿 4.2 没有这一列，分页按 `id DESC` 排序即可（`id` 单调递增，等价于创建顺序）。

- [ ] **Step 4: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=SchemaSmokeIT`

Expected: PASS（2 个用例）。

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/resources/db/migration/V2__build_runtime.sql backend/src/test/java/com/local/cicd/support/SchemaSmokeIT.java
git commit -m "feat: 构建运行类表结构（build/build_stage/deploy_record/webhook_delivery）"
```

---

### Task 3: 运行类实体与仓库

**Files:**
- Create: `backend/src/main/java/com/local/cicd/build/BuildStatus.java`
- Create: `backend/src/main/java/com/local/cicd/build/TriggerType.java`
- Create: `backend/src/main/java/com/local/cicd/build/StageType.java`
- Create: `backend/src/main/java/com/local/cicd/build/StageStatus.java`
- Create: `backend/src/main/java/com/local/cicd/build/Build.java`
- Create: `backend/src/main/java/com/local/cicd/build/BuildRepository.java`
- Create: `backend/src/main/java/com/local/cicd/build/BuildStage.java`
- Create: `backend/src/main/java/com/local/cicd/build/BuildStageRepository.java`
- Create: `backend/src/main/java/com/local/cicd/build/DeployRecord.java`
- Create: `backend/src/main/java/com/local/cicd/build/DeployRecordRepository.java`
- Create: `backend/src/main/java/com/local/cicd/build/WebhookDelivery.java`
- Create: `backend/src/main/java/com/local/cicd/build/WebhookDeliveryRepository.java`
- Test: `backend/src/test/java/com/local/cicd/build/BuildRepositoryIT.java`

**Interfaces:**
- Consumes: `AbstractIntegrationTest`、M1 的 `ProjectRepository`
- Produces:
  - `BuildStatus { QUEUED, RUNNING, SUCCESS, FAILED, CANCELLED, INTERRUPTED }` + `terminal()`
  - `StageStatus { PENDING, RUNNING, SUCCESS, FAILED, SKIPPED, WARNING, CANCELLED }`
  - `StageType { CLONE, BUILD, TAG, IMAGE, PUSH, PREPARE, DEPLOY }`（枚举顺序即执行顺序）
  - `TriggerType { MANUAL, WEBHOOK }`
  - `BuildRepository`：`maxBuildNo(long)`、`existsByProjectIdAndStatus`、`findByProjectId`（分页）、`findByStatus`、`findFirstByProjectIdOrderByBuildNoDesc`
  - `BuildStageRepository`：`findByBuildIdOrderByIdAsc`、`findByBuildIdAndStage`、`findByBuildIdAndStatus`

- [ ] **Step 1: 写失败测试**

`BuildRepositoryIT.java`：

```java
package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import com.local.cicd.support.AbstractIntegrationTest;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

class BuildRepositoryIT extends AbstractIntegrationTest {

    @Autowired
    BuildRepository builds;

    @Autowired
    BuildStageRepository stages;

    @Autowired
    ProjectRepository projects;

    private long project(String slug) {
        Project p = new Project();
        p.setName(slug);
        p.setSlug(slug);
        p.setRepoUrl("https://example.com/" + slug + ".git");
        return projects.save(p).getId();
    }

    private Build build(long projectId, int buildNo, BuildStatus status, String tagName) {
        Build b = new Build();
        b.setProjectId(projectId);
        b.setBuildNo(buildNo);
        b.setStatus(status);
        b.setTriggerType(TriggerType.MANUAL);
        b.setTagName(tagName);
        return builds.saveAndFlush(b);
    }

    @Test
    void reportsMaxBuildNoPerProject() {
        long a = project("repo-a");
        long b = project("repo-b");

        assertThat(builds.maxBuildNo(a)).isZero();
        build(a, 1, BuildStatus.SUCCESS, null);
        build(a, 2, BuildStatus.FAILED, null);
        build(b, 1, BuildStatus.SUCCESS, null);

        assertThat(builds.maxBuildNo(a)).isEqualTo(2);
        assertThat(builds.maxBuildNo(b)).isEqualTo(1);
    }

    @Test
    void findsLatestBuildOfProject() {
        long a = project("repo-latest");
        build(a, 1, BuildStatus.SUCCESS, null);
        build(a, 3, BuildStatus.QUEUED, null);

        assertThat(builds.findFirstByProjectIdOrderByBuildNoDesc(a))
            .get().extracting(Build::getBuildNo).isEqualTo(3);
    }

    @Test
    void pagesByProjectAndStatus() {
        long a = project("repo-page");
        build(a, 1, BuildStatus.SUCCESS, null);
        build(a, 2, BuildStatus.FAILED, null);
        build(a, 3, BuildStatus.SUCCESS, null);

        Page<Build> success = builds.findByProjectIdAndStatus(a, BuildStatus.SUCCESS,
            PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "id")));

        assertThat(success.getTotalElements()).isEqualTo(2);
        assertThat(success.getContent()).extracting(Build::getBuildNo).containsExactly(3);
        assertThat(builds.existsByProjectIdAndStatus(a, BuildStatus.RUNNING)).isFalse();
        assertThat(builds.existsByProjectIdAndStatus(a, BuildStatus.FAILED)).isTrue();
    }

    @Test
    void rejectsDuplicateTagNameWithinProject() {
        long a = project("repo-tag");
        build(a, 1, BuildStatus.SUCCESS, "v1.0.0-261201-01");

        assertThatThrownBy(() -> build(a, 2, BuildStatus.QUEUED, "v1.0.0-261201-01"))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void allowsMultipleBuildsWithoutTag() {
        long a = project("repo-null-tag");
        build(a, 1, BuildStatus.QUEUED, null);
        build(a, 2, BuildStatus.QUEUED, null);

        assertThat(builds.findByProjectId(a, PageRequest.of(0, 10)).getTotalElements())
            .isEqualTo(2);
    }

    @Test
    void rejectsDuplicateStageForBuild() {
        long a = project("repo-stage");
        Build b = build(a, 1, BuildStatus.QUEUED, null);
        BuildStage stage = new BuildStage();
        stage.setBuildId(b.getId());
        stage.setStage(StageType.CLONE);
        stage.setStatus(StageStatus.PENDING);
        stages.saveAndFlush(stage);

        BuildStage duplicate = new BuildStage();
        duplicate.setBuildId(b.getId());
        duplicate.setStage(StageType.CLONE);
        duplicate.setStatus(StageStatus.PENDING);

        assertThatThrownBy(() -> stages.saveAndFlush(duplicate))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void storesStageTimestampsAndExitCode() {
        long a = project("repo-stage-fields");
        Build b = build(a, 1, BuildStatus.RUNNING, null);
        LocalDateTime now = LocalDateTime.now();
        BuildStage stage = new BuildStage();
        stage.setBuildId(b.getId());
        stage.setStage(StageType.BUILD);
        stage.setStatus(StageStatus.FAILED);
        stage.setExitCode(1);
        stage.setMessage("mvn 退出码 1");
        stage.setStartedAt(now);
        stage.setFinishedAt(now);
        stages.saveAndFlush(stage);

        BuildStage loaded = stages.findByBuildIdAndStage(b.getId(), StageType.BUILD).orElseThrow();
        assertThat(loaded.getExitCode()).isEqualTo(1);
        assertThat(loaded.getStatus()).isEqualTo(StageStatus.FAILED);
        assertThat(loaded.getMessage()).isEqualTo("mvn 退出码 1");
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=BuildRepositoryIT`

Expected: 编译失败（找不到 `Build` / `StageType`）。

- [ ] **Step 3: 写四个枚举**

`BuildStatus.java`：

```java
package com.local.cicd.build;

public enum BuildStatus {
    QUEUED, RUNNING, SUCCESS, FAILED, CANCELLED, INTERRUPTED;

    public boolean terminal() {
        return this != QUEUED && this != RUNNING;
    }
}
```

`StageStatus.java`：

```java
package com.local.cicd.build;

public enum StageStatus {
    PENDING, RUNNING, SUCCESS, FAILED, SKIPPED, WARNING, CANCELLED;

    public boolean terminal() {
        return this != PENDING && this != RUNNING;
    }
}
```

`StageType.java`（顺序即执行顺序，构造函数里断言一次，防止有人重排）：

```java
package com.local.cicd.build;

public enum StageType {
    CLONE, BUILD, TAG, IMAGE, PUSH, PREPARE, DEPLOY
}
```

`TriggerType.java`：

```java
package com.local.cicd.build;

public enum TriggerType {
    MANUAL, WEBHOOK
}
```

- [ ] **Step 4: 写实体**

`Build.java`：

```java
package com.local.cicd.build;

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
@Table(name = "build")
@Getter
@Setter
@NoArgsConstructor
public class Build {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "build_no", nullable = false)
    private Integer buildNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BuildStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false, length = 20)
    private TriggerType triggerType;

    @Column(name = "trigger_by", length = 200)
    private String triggerBy;

    @Column(length = 200)
    private String branch;

    @Column(name = "commit_sha", length = 64)
    private String commitSha;

    @Column(name = "commit_message", length = 1000)
    private String commitMessage;

    @Column(name = "pom_version", length = 100)
    private String pomVersion;

    @Column(name = "tag_name", length = 200)
    private String tagName;

    @Column(name = "image_ref", length = 500)
    private String imageRef;

    @Column(name = "artifact_path", length = 500)
    private String artifactPath;

    @Enumerated(EnumType.STRING)
    @Column(name = "current_stage", length = 20)
    private StageType currentStage;

    @Enumerated(EnumType.STRING)
    @Column(name = "error_stage", length = 20)
    private StageType errorStage;

    @Column(name = "error_message", length = 4000)
    private String errorMessage;

    @Column(name = "log_path", length = 500)
    private String logPath;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    @Column(name = "duration_ms")
    private Long durationMs;
}
```

`BuildStage.java`：

```java
package com.local.cicd.build;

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
@Table(name = "build_stage")
@Getter
@Setter
@NoArgsConstructor
public class BuildStage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "build_id", nullable = false)
    private Long buildId;

    @Enumerated(EnumType.STRING)
    @Column(name = "stage", nullable = false, length = 20)
    private StageType stage;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private StageStatus status;

    @Column(name = "exit_code")
    private Integer exitCode;

    @Column(length = 4000)
    private String message;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;
}
```

`DeployRecord.java`：

```java
package com.local.cicd.build;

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
@Table(name = "deploy_record")
@Getter
@Setter
@NoArgsConstructor
public class DeployRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "build_id")
    private Long buildId;

    @Column(name = "image_ref", length = 500)
    private String imageRef;

    @Column(length = 20)
    private String status;

    @Column(length = 4000)
    private String message;

    @Column(name = "config_snapshot", columnDefinition = "TEXT")
    private String configSnapshot;

    @Column(name = "compose_snapshot", columnDefinition = "TEXT")
    private String composeSnapshot;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
```

`WebhookDelivery.java`：

```java
package com.local.cicd.build;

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
@Table(name = "webhook_delivery")
@Getter
@Setter
@NoArgsConstructor
public class WebhookDelivery {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "delivery_id", nullable = false, length = 200)
    private String deliveryId;

    @Column(name = "received_at", nullable = false)
    private LocalDateTime receivedAt;
}
```

- [ ] **Step 5: 写仓库**

`BuildRepository.java`：

```java
package com.local.cicd.build;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BuildRepository extends JpaRepository<Build, Long> {

    @Query("select coalesce(max(b.buildNo), 0) from Build b where b.projectId = :projectId")
    int maxBuildNo(@Param("projectId") long projectId);

    boolean existsByProjectIdAndStatus(Long projectId, BuildStatus status);

    List<Build> findByStatus(BuildStatus status);

    Page<Build> findByProjectId(Long projectId, Pageable pageable);

    Page<Build> findByProjectIdAndStatus(Long projectId, BuildStatus status, Pageable pageable);

    Page<Build> findByStatus(BuildStatus status, Pageable pageable);

    Optional<Build> findFirstByProjectIdOrderByBuildNoDesc(Long projectId);
}
```

`BuildStageRepository.java`：

```java
package com.local.cicd.build;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BuildStageRepository extends JpaRepository<BuildStage, Long> {

    List<BuildStage> findByBuildIdOrderByIdAsc(Long buildId);

    List<BuildStage> findByBuildIdAndStatus(Long buildId, StageStatus status);

    Optional<BuildStage> findByBuildIdAndStage(Long buildId, StageType stage);
}
```

`DeployRecordRepository.java`：

```java
package com.local.cicd.build;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeployRecordRepository extends JpaRepository<DeployRecord, Long> {

    List<DeployRecord> findByProjectIdOrderByIdDesc(Long projectId);
}
```

`WebhookDeliveryRepository.java`：

```java
package com.local.cicd.build;

import org.springframework.data.jpa.repository.JpaRepository;

public interface WebhookDeliveryRepository extends JpaRepository<WebhookDelivery, Long> {

    boolean existsByProjectIdAndDeliveryId(Long projectId, String deliveryId);
}
```

- [ ] **Step 6: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=BuildRepositoryIT`

Expected: PASS（7 个用例）。若 Hibernate `validate` 报类型不一致，改 DDL 对齐实体，**不要**关掉 validate。

- [ ] **Step 7: Commit**

```bash
git add backend/src/main/java/com/local/cicd/build backend/src/test/java/com/local/cicd/build/BuildRepositoryIT.java
git commit -m "feat: 构建运行类实体与仓库"
```

---

### Task 4: CicdProperties 八字段与 EffectiveSettings

**Files:**
- Create: `backend/src/main/java/com/local/cicd/common/CicdProperties.java`（覆盖 M1 版本）
- Create: `backend/src/main/java/com/local/cicd/build/EffectiveSettings.java`
- Create: `backend/src/main/java/com/local/cicd/build/EffectiveSettingsFactory.java`
- Create: `backend/src/test/java/com/local/cicd/support/TestProperties.java`
- Test: `backend/src/test/java/com/local/cicd/common/CicdPropertiesTest.java`
- Test: `backend/src/test/java/com/local/cicd/build/EffectiveSettingsTest.java`
- Modify: `backend/src/main/resources/application.yml`
- Modify: `backend/src/test/resources/application-test.yml`
- Modify: `backend/src/test/java/com/local/cicd/common/SecretCipherTest.java`
- Modify: `backend/src/test/java/com/local/cicd/git/GitServiceTest.java`
- Modify: `backend/src/test/java/com/local/cicd/git/GitTagTest.java`
- Modify: `backend/src/main/java/com/local/cicd/pipeline/ReleaseTagWorkflow.java`
- Modify: `backend/src/test/java/com/local/cicd/pipeline/ReleaseTagWorkflowIT.java`

**Interfaces:**
- Consumes: `ToolProperties`（M2）
- Produces:
  - `CicdProperties(String home, String secretKey, String tagTimezone, Integer maxConcurrentBuilds, Integer logRetentionDays, Integer workspaceRetention, String serverBaseUrl, ToolProperties tools)`
  - `CicdProperties.tagZone() : ZoneId`、`maxConcurrentBuildsOrDefault() : int`、`logRetentionDaysOrDefault() : int`、`workspaceRetentionOrDefault() : int`
  - `EffectiveSettings`（`slug/branch/buildCommand/jarGlob/modulePath/dockerfilePath/composeFileName/imageRepo/tagPushEnabled/deployEnabled/envName/tagZone/home/maxConcurrentBuilds/logRetentionDays/workspaceRetention`）+ `workspace(long)`、`deployDir()`、`mirrorDir()`、`logFile(long)`、`today()`、`day()`
  - `EffectiveSettingsFactory.create(ResolvedProjectSettings, Boolean tagPushOverride) : EffectiveSettings`
  - `TestProperties.at(Path|String home) : CicdProperties`

- [ ] **Step 1: 写失败测试**

`CicdPropertiesTest.java`：

```java
package com.local.cicd.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.exec.ToolProperties;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class CicdPropertiesTest {

    @Test
    void fillsConventionsWhenEverythingIsNull() {
        CicdProperties p = new CicdProperties(null, null, null, null, null, null, null, null);

        assertThat(p.home()).isEqualTo("./data");
        assertThat(p.secretKey()).isEmpty();
        assertThat(p.tagZone()).isEqualTo(ZoneId.of("Asia/Shanghai"));
        assertThat(p.maxConcurrentBuildsOrDefault()).isEqualTo(2);
        assertThat(p.logRetentionDaysOrDefault()).isEqualTo(30);
        assertThat(p.workspaceRetentionOrDefault()).isEqualTo(5);
        assertThat(p.serverBaseUrl()).isEmpty();
        assertThat(p.tools()).isNotNull();
        assertThat(p.tools().mvn()).isNull();
    }

    @Test
    void keepsExplicitValues() {
        CicdProperties p = new CicdProperties("D:/cicd-data", "KEY", "UTC", 4, 7, 3,
            "https://ci.example.com", new ToolProperties("git", "C:/tools/mvn.cmd", "docker"));

        assertThat(p.home()).isEqualTo("D:/cicd-data");
        assertThat(p.tagZone()).isEqualTo(ZoneId.of("UTC"));
        assertThat(p.maxConcurrentBuildsOrDefault()).isEqualTo(4);
        assertThat(p.logRetentionDaysOrDefault()).isEqualTo(7);
        assertThat(p.workspaceRetentionOrDefault()).isEqualTo(3);
        assertThat(p.serverBaseUrl()).isEqualTo("https://ci.example.com");
        assertThat(p.tools().mvn()).isEqualTo("C:/tools/mvn.cmd");
    }

    @Test
    void rejectsInvalidTimezone() {
        CicdProperties p = new CicdProperties("./data", "KEY", "Mars/Olympus", 2, 30, 5, null, null);

        assertThatThrownBy(p::tagZone)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CICD_TAG_TIMEZONE");
    }

    @Test
    void ignoresNonPositiveConcurrency() {
        CicdProperties p = new CicdProperties("./data", "KEY", "Asia/Shanghai", 0, -1, -5, null, null);

        assertThat(p.maxConcurrentBuildsOrDefault()).isEqualTo(2);
        assertThat(p.logRetentionDaysOrDefault()).isEqualTo(30);
        assertThat(p.workspaceRetentionOrDefault()).isEqualTo(5);
    }
}
```

`EffectiveSettingsTest.java`：

```java
package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.exec.ToolProperties;
import java.nio.file.Path;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class EffectiveSettingsTest {

    private final EffectiveSettingsFactory factory = new EffectiveSettingsFactory(
        new CicdProperties("/srv/cicd", "KEY", "UTC", 3, 14, 2,
            "https://ci.example.com", new ToolProperties(null, null, null)));

    private com.local.cicd.project.ResolvedProjectSettings resolved() {
        return new com.local.cicd.project.ResolvedProjectSettings(
            "demo", "main", "mvn -B clean package", "target/*.jar", "service-a",
            "Dockerfile", "docker-compose.yml", "registry.example.com/team/demo",
            true, true, "prod");
    }

    @Test
    void mergesGlobalConfigIntoSettings() {
        EffectiveSettings settings = factory.create(resolved(), null);

        assertThat(settings.slug()).isEqualTo("demo");
        assertThat(settings.buildCommand()).isEqualTo("mvn -B clean package");
        assertThat(settings.tagZone()).isEqualTo(ZoneId.of("UTC"));
        assertThat(settings.maxConcurrentBuilds()).isEqualTo(3);
        assertThat(settings.logRetentionDays()).isEqualTo(14);
        assertThat(settings.workspaceRetention()).isEqualTo(2);
        assertThat(settings.tagPushEnabled()).isTrue();
    }

    @Test
    void buildLevelOverrideWinsForTagPush() {
        assertThat(factory.create(resolved(), Boolean.FALSE).tagPushEnabled()).isFalse();
        assertThat(factory.create(resolved(), Boolean.TRUE).tagPushEnabled()).isTrue();
    }

    @Test
    void derivesAllPathsFromHome() {
        EffectiveSettings settings = factory.create(resolved(), null);
        Path home = Path.of("/srv/cicd").toAbsolutePath().normalize();

        assertThat(settings.workspace(12L)).isEqualTo(home.resolve("workspaces/demo/12"));
        assertThat(settings.deployDir()).isEqualTo(home.resolve("deploy/demo"));
        assertThat(settings.mirrorDir()).isEqualTo(home.resolve("repos/demo.git"));
        assertThat(settings.logFile(12L)).isEqualTo(home.resolve("logs/demo/12.log"));
    }

    @Test
    void dayUsesConfiguredTimezone() {
        assertThat(factory.create(resolved(), null).tagZone()).isEqualTo(ZoneId.of("UTC"));
        assertThat(factory.create(resolved(), null).day()).hasSize(6);
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=CicdPropertiesTest,EffectiveSettingsTest`

Expected: 编译失败（`CicdProperties` 仍是 2 字段）。

- [ ] **Step 3: 写 `CicdProperties`**

```java
package com.local.cicd.common;

import com.local.cicd.exec.ToolProperties;
import java.time.DateTimeException;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "cicd")
public record CicdProperties(
    String home,
    String secretKey,
    String tagTimezone,
    Integer maxConcurrentBuilds,
    Integer logRetentionDays,
    Integer workspaceRetention,
    String serverBaseUrl,
    ToolProperties tools
) {

    public static final String DEFAULT_HOME = "./data";
    public static final String DEFAULT_TAG_TIMEZONE = "Asia/Shanghai";
    public static final int DEFAULT_MAX_CONCURRENT_BUILDS = 2;
    public static final int DEFAULT_LOG_RETENTION_DAYS = 30;
    public static final int DEFAULT_WORKSPACE_RETENTION = 5;

    public CicdProperties {
        home = blankToDefault(home, DEFAULT_HOME);
        secretKey = secretKey == null ? "" : secretKey.trim();
        tagTimezone = blankToDefault(tagTimezone, DEFAULT_TAG_TIMEZONE);
        maxConcurrentBuilds = positiveOr(maxConcurrentBuilds, DEFAULT_MAX_CONCURRENT_BUILDS);
        logRetentionDays = positiveOr(logRetentionDays, DEFAULT_LOG_RETENTION_DAYS);
        workspaceRetention = nonNegativeOr(workspaceRetention, DEFAULT_WORKSPACE_RETENTION);
        serverBaseUrl = serverBaseUrl == null ? "" : serverBaseUrl.trim();
        tools = tools == null ? new ToolProperties(null, null, null) : tools;
    }

    public ZoneId tagZone() {
        try {
            return ZoneId.of(tagTimezone);
        } catch (DateTimeException e) {
            throw new IllegalStateException("CICD_TAG_TIMEZONE 不是合法时区: " + tagTimezone, e);
        }
    }

    public int maxConcurrentBuildsOrDefault() {
        return maxConcurrentBuilds;
    }

    public int logRetentionDaysOrDefault() {
        return logRetentionDays;
    }

    public int workspaceRetentionOrDefault() {
        return workspaceRetention;
    }

    private static String blankToDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static int positiveOr(Integer value, int fallback) {
        return value == null || value <= 0 ? fallback : value;
    }

    private static int nonNegativeOr(Integer value, int fallback) {
        return value == null || value < 0 ? fallback : value;
    }
}
```

- [ ] **Step 4: 写 `EffectiveSettings` 与工厂**

`EffectiveSettings.java`：

```java
package com.local.cicd.build;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

public record EffectiveSettings(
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
    String envName,
    ZoneId tagZone,
    Path home,
    int maxConcurrentBuilds,
    int logRetentionDays,
    int workspaceRetention
) {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyMMdd");

    public Path workspace(long buildNo) {
        return home.resolve("workspaces").resolve(slug).resolve(Long.toString(buildNo));
    }

    public Path deployDir() {
        return home.resolve("deploy").resolve(slug);
    }

    public Path mirrorDir() {
        return home.resolve("repos").resolve(slug + ".git");
    }

    public Path logFile(long buildNo) {
        return home.resolve("logs").resolve(slug).resolve(buildNo + ".log");
    }

    public LocalDate today() {
        return LocalDate.now(tagZone);
    }

    public String day() {
        return DAY.format(today());
    }
}
```

`EffectiveSettingsFactory.java`：

```java
package com.local.cicd.build;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.project.ResolvedProjectSettings;
import java.nio.file.Path;
import org.springframework.stereotype.Component;

@Component
public class EffectiveSettingsFactory {

    private final CicdProperties properties;

    public EffectiveSettingsFactory(CicdProperties properties) {
        this.properties = properties;
    }

    public EffectiveSettings create(ResolvedProjectSettings settings) {
        return create(settings, null);
    }

    public EffectiveSettings create(ResolvedProjectSettings settings, Boolean tagPushOverride) {
        return new EffectiveSettings(
            settings.slug(),
            settings.branch(),
            settings.buildCommand(),
            settings.jarGlob(),
            settings.modulePath(),
            settings.dockerfilePath(),
            settings.composeFileName(),
            settings.imageRepo(),
            tagPushOverride == null ? settings.tagPushEnabled() : tagPushOverride,
            settings.deployEnabled(),
            settings.envName(),
            properties.tagZone(),
            Path.of(properties.home()).toAbsolutePath().normalize(),
            properties.maxConcurrentBuildsOrDefault(),
            properties.logRetentionDaysOrDefault(),
            properties.workspaceRetentionOrDefault());
    }
}
```

- [ ] **Step 5: 写测试用属性工厂**

`support/TestProperties.java`：

```java
package com.local.cicd.support;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.exec.ToolProperties;
import java.nio.file.Path;

public final class TestProperties {

    public static final String SECRET_KEY = "dGVzdC1rZXktMzItYnl0ZXMtbG9uZy1mb3ItYWVzMjU2ISE=";

    private TestProperties() {
    }

    public static CicdProperties at(Path home) {
        return at(home.toString());
    }

    public static CicdProperties at(String home) {
        return new CicdProperties(home, SECRET_KEY, "Asia/Shanghai", 2, 30, 5, null,
            new ToolProperties(null, null, null));
    }
}
```

- [ ] **Step 6: 修正 M1/M2 里的构造调用与硬编码时区**

要改的文件与改法（逐处替换，不要留 2 参数调用）：

1. `backend/src/test/java/com/local/cicd/common/SecretCipherTest.java`
   - `private final SecretCipher cipher = new SecretCipher(new CicdProperties("/tmp", KEY));`
     → `private final SecretCipher cipher = new SecretCipher(TestProperties.at(Path.of("/tmp")));`
   - `new SecretCipher(new CicdProperties("/tmp", "c2hvcnQ="))`
     → `new SecretCipher(new CicdProperties("/tmp", "c2hvcnQ=", null, null, null, null, null, null))`
   - 顶部加 `import com.local.cicd.support.TestProperties;` 与 `import java.nio.file.Path;`，`KEY` 常量可以删掉（不再使用）。
2. `backend/src/test/java/com/local/cicd/git/GitServiceTest.java`
   - `new CicdProperties(home.toString(), KEY)` → `TestProperties.at(home)`，删掉本地 `KEY`。
3. `backend/src/test/java/com/local/cicd/git/GitTagTest.java`：同上。
4. `backend/src/test/java/com/local/cicd/pipeline/ReleaseTagWorkflowIT.java`：同上，并给 `ReleaseTagWorkflow` 构造多传一个 `CicdProperties`：

```java
ReleaseTagWorkflow workflow = new ReleaseTagWorkflow(
    projectService, settingsResolver, credentialService,
    new com.local.cicd.git.GitService(new ProcessCommandRunner(),
        new CommandResolver(new ToolProperties(null, null, null)),
        new PomVersionReader(),
        TestProperties.at(Files.createTempDirectory("wf-home-"))),
    tagSequenceStore, registryRepository,
    TestProperties.at(Files.createTempDirectory("wf-home-")));
```

5. `backend/src/main/java/com/local/cicd/pipeline/ReleaseTagWorkflow.java`：构造多一个 `CicdProperties properties` 字段，删除 `ZoneId.of("Asia/Shanghai")`：

```java
    private final CicdProperties properties;

    public ReleaseTagWorkflow(ProjectService projectService,
                              ProjectSettingsResolver settingsResolver,
                              CredentialService credentialService,
                              GitService gitService,
                              TagSequenceStore tagSequenceStore,
                              RegistryRepository registryRepository,
                              CicdProperties properties) {
        // 前 6 个赋值不变，末尾增加：
        this.properties = properties;
    }
```

```java
        LocalDate today = LocalDate.now(properties.tagZone());
```

- [ ] **Step 7: 更新两处 YAML**

`application.yml` 的 `cicd:` 段改为：

```yaml
cicd:
  home: ${CICD_HOME:./data}
  secret-key: ${CICD_SECRET_KEY:}
  tag-timezone: ${CICD_TAG_TIMEZONE:Asia/Shanghai}
  max-concurrent-builds: ${CICD_MAX_CONCURRENT_BUILDS:2}
  log-retention-days: ${CICD_LOG_RETENTION_DAYS:30}
  workspace-retention: ${CICD_WORKSPACE_RETENTION:5}
  server-base-url: ${CICD_SERVER_BASE_URL:}
  dispatch:
    enabled: ${CICD_DISPATCH_ENABLED:true}
  tools:
    git: ${CICD_TOOLS_GIT:}
    mvn: ${CICD_TOOLS_MVN:}
    docker: ${CICD_TOOLS_DOCKER:}
```

`spring:` 段补一行（SSE 长连接不被容器提前掐断）：

```yaml
spring:
  mvc:
    async:
      request-timeout: -1
```

`application-test.yml` 整体替换为：

```yaml
spring:
  jpa:
    hibernate:
      ddl-auto: validate
cicd:
  home: ${java.io.tmpdir}/cicd-test
  secret-key: dGVzdC1rZXktMzItYnl0ZXMtbG9uZy1mb3ItYWVzMjU2ISE=
  tag-timezone: Asia/Shanghai
  max-concurrent-builds: 2
  log-retention-days: 30
  workspace-retention: 5
  server-base-url: http://localhost:0
  pipeline:
    allow-missing-stages: true
  dispatch:
    enabled: false
  tools:
    git:
    mvn:
    docker:
```

`dispatch.enabled=false` 是测试专用开关（任务 8 实现）：让建单接口只落库、不起后台线程，避免并发用例互相踩数据；只有 `BuildDispatcherIT` 把它打开。

- [ ] **Step 8: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=CicdPropertiesTest,EffectiveSettingsTest`

Expected: PASS（8 个用例）。

Run: `cd backend && ./mvnw -q test -Dtest=SecretCipherTest,GitServiceTest,GitTagTest,ReleaseTagWorkflowIT`

Expected: 全部 PASS（构造调用已对齐 8 参数）。

- [ ] **Step 9: Commit**

```bash
git add backend/src/main/java/com/local/cicd/common/CicdProperties.java backend/src/main/java/com/local/cicd/build/EffectiveSettings.java backend/src/main/java/com/local/cicd/build/EffectiveSettingsFactory.java backend/src/main/java/com/local/cicd/pipeline/ReleaseTagWorkflow.java backend/src/main/resources/application.yml backend/src/test
git commit -m "feat: 全局配置八字段与执行期参数合成"
```

---

### Task 5: 日志层与脱敏

**Files:**
- Create: `backend/src/main/java/com/local/cicd/build/log/BuildLog.java`
- Create: `backend/src/main/java/com/local/cicd/build/log/BuildLogException.java`
- Create: `backend/src/main/java/com/local/cicd/build/log/FileBuildLog.java`
- Create: `backend/src/main/java/com/local/cicd/build/log/SecretMasker.java`
- Create: `backend/src/main/java/com/local/cicd/build/log/SecretMaskerFactory.java`
- Create: `backend/src/main/java/com/local/cicd/build/log/BuildLogFactory.java`
- Create: `backend/src/main/java/com/local/cicd/build/log/BuildLogReader.java`
- Test: `backend/src/test/java/com/local/cicd/build/log/FileBuildLogTest.java`
- Test: `backend/src/test/java/com/local/cicd/build/log/SecretMaskerTest.java`
- Test: `backend/src/test/java/com/local/cicd/build/log/BuildLogReaderTest.java`
- Test: `backend/src/test/java/com/local/cicd/build/log/SecretMaskerFactoryIT.java`

**Interfaces:**
- Consumes: `StageType`、`StageStatus`（任务 3）、`Masker`（M1）、`ProjectVariableRepository`/`CredentialRepository`/`RegistryRepository`/`SecretCipher`（M1）
- Produces:
  - `BuildLog { void line(String); void stage(StageType, StageStatus, String); Path path(); }`
  - `FileBuildLog implements BuildLog, AutoCloseable`（行格式 `[STAGE] 内容`，写前脱敏，每次写后 flush）
  - `SecretMasker.of(Collection<String>) : SecretMasker`、`SecretMasker.none()`、`mask(String) : String`
  - `SecretMaskerFactory.forProject(Project) : SecretMasker`
  - `BuildLogFactory.open(Project, long buildNo) : FileBuildLog`（路径 `{CICD_HOME}/logs/{slug}/{buildNo}.log`）
  - `BuildLogReader.read(Path, long offset) : Tail`，`Tail(long offset, List<String> lines)`

- [ ] **Step 1: 写失败测试**

`SecretMaskerTest.java`：

```java
package com.local.cicd.build.log;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class SecretMaskerTest {

    @Test
    void replacesEveryOccurrenceWithFixedWidthMask() {
        SecretMasker masker = SecretMasker.of(List.of("super-secret"));

        assertThat(masker.mask("pw=super-secret; again super-secret"))
            .isEqualTo("pw=********; again ********");
    }

    @Test
    void masksLongerSecretsFirst() {
        SecretMasker masker = SecretMasker.of(List.of("abc", "abcdefgh", "abcd"));

        assertThat(masker.mask("abcdefgh")).isEqualTo("********");
    }

    @Test
    void ignoresBlankAndTooShortValues() {
        SecretMasker masker = SecretMasker.of(java.util.Arrays.asList(null, "", "  ", "ab", "abcd"));

        assertThat(masker.size()).isEqualTo(1);
        assertThat(masker.mask("ab and abcd")).isEqualTo("ab and ********");
    }

    @Test
    void returnsInputWhenNothingToMask() {
        assertThat(SecretMasker.none().mask("plain text")).isEqualTo("plain text");
        assertThat(SecretMasker.none().mask(null)).isNull();
    }
}
```

`FileBuildLogTest.java`：

```java
package com.local.cicd.build.log;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileBuildLogTest {

    @TempDir
    Path tempDir;

    @Test
    void prefixesStageMasksSecretsAndFlushes() throws Exception {
        Path file = tempDir.resolve("logs/demo/1.log");

        FileBuildLog log = new FileBuildLog(file, SecretMasker.of(List.of("super-secret")));
        try (log) {
            log.stage(StageType.CLONE, StageStatus.RUNNING, "开始克隆");
            log.line("token=super-secret");
            log.stage(StageType.CLONE, StageStatus.SUCCESS, "完成");
        }

        assertThat(log.file()).isEqualTo(file);
        String content = Files.readString(file, StandardCharsets.UTF_8);
        assertThat(content).contains("[CLONE] == RUNNING 开始克隆");
        assertThat(content).contains("[CLONE] token=********");
        assertThat(content).contains("[CLONE] == SUCCESS 完成");
        assertThat(content).doesNotContain("super-secret");
    }

    @Test
    void usesBuildPrefixBeforeAnyStage() throws Exception {
        Path file = tempDir.resolve("logs/demo/2.log");

        try (FileBuildLog log = new FileBuildLog(file, SecretMasker.none())) {
            log.line("构建 #2 开始");
        }

        assertThat(Files.readString(file)).contains("[BUILD] 构建 #2 开始");
    }

    @Test
    void truncatesPreviousFileForSameBuild() throws Exception {
        Path file = tempDir.resolve("logs/demo/3.log");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "stale\n");

        try (FileBuildLog log = new FileBuildLog(file, SecretMasker.none())) {
            log.line("fresh");
        }

        assertThat(Files.readString(file)).doesNotContain("stale").contains("fresh");
    }
}
```

`BuildLogReaderTest.java`：

```java
package com.local.cicd.build.log;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BuildLogReaderTest {

    @TempDir
    Path tempDir;

    @Test
    void returnsOnlyCompleteLinesAndNewOffset() throws Exception {
        Path file = tempDir.resolve("1.log");
        Files.writeString(file, "[CLONE] a\n[CLONE] b\n[CLONE] partial", StandardCharsets.UTF_8);

        BuildLogReader.Tail tail = BuildLogReader.read(file, 0);

        assertThat(tail.lines()).containsExactly("[CLONE] a", "[CLONE] b");
        assertThat(tail.offset()).isEqualTo(("[CLONE] a\n[CLONE] b\n").getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    void continuesFromOffset() throws Exception {
        Path file = tempDir.resolve("2.log");
        Files.writeString(file, "[CLONE] a\n", StandardCharsets.UTF_8);
        BuildLogReader.Tail first = BuildLogReader.read(file, 0);

        Files.writeString(file, "[BUILD] b\n", StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        BuildLogReader.Tail second = BuildLogReader.read(file, first.offset());

        assertThat(second.lines()).containsExactly("[BUILD] b");
        assertThat(BuildLogReader.read(file, second.offset()).lines()).isEmpty();
    }

    @Test
    void returnsEmptyForMissingFile() {
        BuildLogReader.Tail tail = BuildLogReader.read(tempDir.resolve("missing.log"), 5);

        assertThat(tail.lines()).isEmpty();
        assertThat(tail.offset()).isEqualTo(5);
    }
}
```

`SecretMaskerFactoryIT.java`：

```java
package com.local.cicd.build.log;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.registry.CredentialService;
import com.local.cicd.registry.CredentialType;
import com.local.cicd.registry.RegistryService;
import com.local.cicd.registry.dto.CredentialRequest;
import com.local.cicd.registry.dto.RegistryRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.variable.VariableService;
import com.local.cicd.variable.dto.VariableRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class SecretMaskerFactoryIT extends AbstractIntegrationTest {

    @Autowired
    SecretMaskerFactory factory;

    @Autowired
    ProjectService projectService;

    @Autowired
    VariableService variableService;

    @Autowired
    CredentialService credentialService;

    @Autowired
    RegistryService registryService;

    @Test
    void collectsVariablesRegistryPasswordAndGitSecret() {
        var credential = credentialService.create(new CredentialRequest(
            "deploy-key", CredentialType.HTTPS_TOKEN, "git", "ghp-token-value-123"));
        var registry = registryService.create(new RegistryRequest(
            "reg", "registry.example.com", "team", "robot", "reg-password-value"));

        var project = projectService.create(new ProjectRequest(
            "Mask Demo", "https://example.com/mask.git", credential.getId(), "main",
            null, null, null, false, registry.getId(), null,
            null, null, null, null, null, null, false, null));

        variableService.upsert(project.getId(),
            new VariableRequest("db.password", "var-secret-value", true, null));
        variableService.upsert(project.getId(),
            new VariableRequest("app.port", "8081", false, null));

        SecretMasker masker = factory.forProject(projectService.get(project.getId()));

        assertThat(masker.mask("pwd=var-secret-value token=ghp-token-value-123 "
            + "reg=reg-password-value port=8081"))
            .isEqualTo("pwd=******** token=******** reg=******** port=8081");
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=SecretMaskerTest,FileBuildLogTest,BuildLogReaderTest,SecretMaskerFactoryIT`

Expected: 编译失败。

- [ ] **Step 3: 写接口与异常**

`BuildLog.java`：

```java
package com.local.cicd.build.log;

import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import java.nio.file.Path;

public interface BuildLog {

    void line(String text);

    void stage(StageType type, StageStatus status, String message);

    Path path();
}
```

`BuildLogException.java`：

```java
package com.local.cicd.build.log;

public class BuildLogException extends RuntimeException {

    public BuildLogException(String message) {
        super(message);
    }

    public BuildLogException(String message, Throwable cause) {
        super(message, cause);
    }
}
```

- [ ] **Step 4: 写 `SecretMasker`**

```java
package com.local.cicd.build.log;

import com.local.cicd.common.Masker;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * 日志层脱敏。低于 4 个字符的值不参与替换：单字符密码会把整份日志打成星号，
 * 反而让排障失效；这类值在预览与快照里同样不会以明文出现。
 */
public final class SecretMasker {

    private static final int MIN_MASK_LENGTH = 4;

    private final List<String> secrets;

    private SecretMasker(List<String> secrets) {
        this.secrets = secrets;
    }

    public static SecretMasker none() {
        return new SecretMasker(List.of());
    }

    public static SecretMasker of(Collection<String> values) {
        if (values == null) {
            return none();
        }
        List<String> secrets = values.stream()
            .filter(value -> value != null && value.length() >= MIN_MASK_LENGTH)
            .distinct()
            .sorted(Comparator.comparingInt(String::length).reversed())
            .toList();
        return new SecretMasker(secrets);
    }

    public String mask(String text) {
        if (text == null || text.isEmpty() || secrets.isEmpty()) {
            return text;
        }
        String result = text;
        for (String secret : secrets) {
            result = result.replace(secret, Masker.MASK);
        }
        return result;
    }

    public int size() {
        return secrets.size();
    }
}
```

- [ ] **Step 5: 写 `FileBuildLog`**

```java
package com.local.cicd.build.log;

import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

public class FileBuildLog implements BuildLog, AutoCloseable {

    private final Path path;
    private final SecretMasker masker;
    private final BufferedWriter writer;
    private StageType currentStage;

    public FileBuildLog(Path path, SecretMasker masker) {
        this.path = path;
        this.masker = masker;
        try {
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            this.writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING);
        } catch (IOException e) {
            throw new BuildLogException("创建构建日志失败: " + path, e);
        }
    }

    @Override
    public synchronized void line(String text) {
        String prefix = currentStage == null ? "BUILD" : currentStage.name();
        write(prefix, text == null ? "" : text);
    }

    @Override
    public synchronized void stage(StageType type, StageStatus status, String message) {
        if (status == StageStatus.RUNNING) {
            currentStage = type;
        }
        String detail = message == null || message.isBlank() ? "" : " " + message;
        write(type.name(), "== " + status.name() + detail);
    }

    @Override
    public Path path() {
        return path;
    }

    public Path file() {
        return path;
    }

    private void write(String prefix, String text) {
        try {
            writer.write("[" + prefix + "] " + masker.mask(text));
            writer.newLine();
            writer.flush();
        } catch (IOException e) {
            throw new BuildLogException("写构建日志失败: " + path, e);
        }
    }

    @Override
    public synchronized void close() {
        try {
            writer.close();
        } catch (IOException ignored) {
            // 关闭失败不改变构建结论
        }
    }
}
```

- [ ] **Step 6: 写脱敏工厂与日志工厂**

`SecretMaskerFactory.java`：

```java
package com.local.cicd.build.log;

import com.local.cicd.common.SecretCipher;
import com.local.cicd.project.Project;
import com.local.cicd.registry.CredentialRepository;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.variable.ProjectVariableRepository;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class SecretMaskerFactory {

    private final ProjectVariableRepository variables;
    private final CredentialRepository credentials;
    private final RegistryRepository registries;
    private final SecretCipher cipher;

    public SecretMaskerFactory(ProjectVariableRepository variables,
                               CredentialRepository credentials,
                               RegistryRepository registries,
                               SecretCipher cipher) {
        this.variables = variables;
        this.credentials = credentials;
        this.registries = registries;
        this.cipher = cipher;
    }

    public SecretMasker forProject(Project project) {
        List<String> values = new ArrayList<>();
        variables.findByProjectIdOrderByKeyAsc(project.getId()).stream()
            .filter(variable -> Boolean.TRUE.equals(variable.getIsSecret()))
            .map(variable -> cipher.decrypt(variable.getValueEnc()))
            .forEach(values::add);
        if (project.getGitCredentialId() != null) {
            credentials.findById(project.getGitCredentialId())
                .ifPresent(credential -> values.add(cipher.decrypt(credential.getSecretEnc())));
        }
        if (project.getRegistryId() != null) {
            registries.findById(project.getRegistryId())
                .ifPresent(registry -> values.add(cipher.decrypt(registry.getPasswordEnc())));
        }
        return SecretMasker.of(values);
    }
}
```

`BuildLogFactory.java`：

```java
package com.local.cicd.build.log;

import com.local.cicd.build.EffectiveSettingsFactory;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectSettingsResolver;
import org.springframework.stereotype.Component;

@Component
public class BuildLogFactory {

    private final EffectiveSettingsFactory settingsFactory;
    private final SecretMaskerFactory maskerFactory;

    public BuildLogFactory(EffectiveSettingsFactory settingsFactory,
                           SecretMaskerFactory maskerFactory) {
        this.settingsFactory = settingsFactory;
        this.maskerFactory = maskerFactory;
    }

    public FileBuildLog open(Project project, long buildNo) {
        var settings = settingsFactory.create(
            new ProjectSettingsResolver().resolve(project, null));
        return new FileBuildLog(settings.logFile(buildNo), maskerFactory.forProject(project));
    }
}
```

注意：这里只借用 `EffectiveSettingsFactory` 的 home 推导，registry 视图传 `null` 不影响日志路径（`logFile` 只依赖 `home/slug/buildNo`）。

- [ ] **Step 7: 写增量读取器**

`BuildLogReader.java`：

```java
package com.local.cicd.build.log;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

public final class BuildLogReader {

    private static final int MAX_CHUNK_BYTES = 64 * 1024;

    private BuildLogReader() {
    }

    public static Tail read(Path file, long offset) {
        if (file == null || !Files.isRegularFile(file)) {
            return new Tail(offset, List.of());
        }
        try {
            long size = Files.size(file);
            if (size <= offset) {
                return new Tail(offset, List.of());
            }
            int length = (int) Math.min(size - offset, MAX_CHUNK_BYTES);
            byte[] buffer = new byte[length];
            int read = 0;
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
                channel.position(offset);
                while (read < length) {
                    int count = channel.read(ByteBuffer.wrap(buffer, read, length - read));
                    if (count < 0) {
                        break;
                    }
                    read += count;
                }
            }
            int lastNewline = -1;
            for (int i = read - 1; i >= 0; i--) {
                if (buffer[i] == '\n') {
                    lastNewline = i;
                    break;
                }
            }
            if (lastNewline < 0) {
                return new Tail(offset, List.of());
            }
            String text = new String(buffer, 0, lastNewline, StandardCharsets.UTF_8);
            return new Tail(offset + lastNewline + 1, text.lines().toList());
        } catch (IOException e) {
            throw new BuildLogException("读取构建日志失败: " + file, e);
        }
    }

    public record Tail(long offset, List<String> lines) {
    }
}
```

- [ ] **Step 8: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=SecretMaskerTest,FileBuildLogTest,BuildLogReaderTest,SecretMaskerFactoryIT`

Expected: PASS（11 个用例）。

- [ ] **Step 9: Commit**

```bash
git add backend/src/main/java/com/local/cicd/build/log backend/src/test/java/com/local/cicd/build/log
git commit -m "feat: 文件构建日志、脱敏与增量读取"
```

---

### Task 6: BuildService（建单、状态流转、取消、分页、启动恢复）

**Files:**
- Create: `backend/src/main/java/com/local/cicd/build/BuildService.java`
- Create: `backend/src/main/java/com/local/cicd/build/BuildRunOptions.java`
- Create: `backend/src/main/java/com/local/cicd/build/BuildCancelRegistry.java`
- Create: `backend/src/main/java/com/local/cicd/build/BuildExecution.java`
- Create: `backend/src/main/java/com/local/cicd/build/BuildContextFactory.java`
- Create: `backend/src/main/java/com/local/cicd/build/dto/BuildRequest.java`
- Create: `backend/src/main/java/com/local/cicd/build/dto/BuildResponse.java`
- Create: `backend/src/main/java/com/local/cicd/build/dto/StageResponse.java`
- Modify: `backend/src/main/java/com/local/cicd/project/ProjectRepository.java`
- Test: `backend/src/test/java/com/local/cicd/build/BuildServiceIT.java`

**Interfaces:**
- Consumes: `BuildRepository`、`BuildStageRepository`、`ProjectRepository`、`BuildLogFactory`（任务 5）、`EffectiveSettingsFactory`（任务 4）、`CommandRunner`（M2，取消用）
- Produces:
  - `BuildService.create(long projectId, BuildRequest) : Build`
  - `BuildService.get/requireBuild/stagesOf/stageResponses/page/pageResponses/response`
  - `BuildService.startRunning/startStage/finishStage/applyArtifacts/attachLog/completeBuild/reserveTag/cancel/recover`
  - `BuildService.RecoveryResult(int interrupted, List<Long> queued)`
  - `BuildCancelRegistry.requestCancel(long)`、`isCancelled(long)`、`arm(long)`、`clear(long)`、`runKey(long) : String`
  - `BuildRunOptions.putTagPush/tagPush/clear`
  - `BuildContextFactory.create(Build) : BuildExecution`
  - `BuildExecution(BuildContext context, FileBuildLog log) implements AutoCloseable`
  - `BuildRequest(String branch, String commit, Boolean tagPush)` + `empty()`
  - `BuildResponse` / `StageResponse`（字段严格按共享契约）

- [ ] **Step 1: 为项目加行锁查询**

`ProjectRepository` 追加（保留已有方法）：

```java
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Project p where p.id = :id")
    Optional<Project> findByIdForUpdate(@Param("id") long id);
```

导入：`jakarta.persistence.LockModeType`、`org.springframework.data.jpa.repository.Lock`、`Query`、`Param`。

- [ ] **Step 2: 写失败测试**

`BuildServiceIT.java`：

```java
package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.build.dto.BuildResponse;
import com.local.cicd.common.ApiException;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

class BuildServiceIT extends AbstractIntegrationTest {

    @Autowired
    BuildService buildService;

    @Autowired
    ProjectService projectService;

    private long project(String name) {
        return projectService.create(new ProjectRequest(name,
            "https://example.com/" + name + ".git", null, "main", null, null, null,
            false, null, null, null, null, null, null, null, null, false, null)).getId();
    }

    @Test
    void createsSequentialBuildNumbersWithSevenPendingStages() {
        long id = project("svc-a");

        Build first = buildService.create(id, BuildRequest.empty());
        Build second = buildService.create(id, BuildRequest.empty());

        assertThat(first.getBuildNo()).isEqualTo(1);
        assertThat(second.getBuildNo()).isEqualTo(2);
        assertThat(first.getStatus()).isEqualTo(BuildStatus.QUEUED);
        assertThat(first.getTriggerType()).isEqualTo(TriggerType.MANUAL);
        assertThat(buildService.stagesOf(first.getId()))
            .extracting(BuildStage::getStage)
            .containsExactly(StageType.CLONE, StageType.BUILD, StageType.TAG,
                StageType.IMAGE, StageType.PUSH, StageType.PREPARE, StageType.DEPLOY);
        assertThat(buildService.stagesOf(first.getId()))
            .extracting(BuildStage::getStatus)
            .containsOnly(StageStatus.PENDING);
    }

    @Test
    void keepsRequestedBranchAndCommit() {
        long id = project("svc-branch");

        Build build = buildService.create(id,
            new BuildRequest("release/1.2", "abc1234", null));

        assertThat(build.getBranch()).isEqualTo("release/1.2");
        assertThat(build.getCommitSha()).isEqualTo("abc1234");
    }

    @Test
    void rejectsSecondBuildWhileOneIsRunning() {
        long id = project("svc-running");
        Build running = buildService.create(id, BuildRequest.empty());
        buildService.startRunning(running.getId());

        assertThatThrownBy(() -> buildService.create(id, BuildRequest.empty()))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("已有构建在运行");
    }

    @Test
    void cancelsQueuedBuildAndSkipsAllStages() {
        long id = project("svc-cancel");
        Build build = buildService.create(id, BuildRequest.empty());

        buildService.cancel(build.getId());

        assertThat(buildService.get(build.getId()).getStatus()).isEqualTo(BuildStatus.CANCELLED);
        assertThat(buildService.stagesOf(build.getId()))
            .extracting(BuildStage::getStatus).containsOnly(StageStatus.SKIPPED);
    }

    @Test
    void refusesToCancelFinishedBuild() {
        long id = project("svc-cancel-done");
        Build build = buildService.create(id, BuildRequest.empty());
        buildService.startRunning(build.getId());
        buildService.completeBuild(build.getId(), BuildStatus.SUCCESS, null, null);

        assertThatThrownBy(() -> buildService.cancel(build.getId()))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("构建已结束");
    }

    @Test
    void pagesBuildsByProjectAndStatus() {
        long a = project("svc-page-a");
        long b = project("svc-page-b");
        Build a1 = buildService.create(a, BuildRequest.empty());
        buildService.create(a, BuildRequest.empty());
        buildService.create(b, BuildRequest.empty());
        buildService.startRunning(a1.getId());
        buildService.completeBuild(a1.getId(), BuildStatus.SUCCESS, null, null);

        var page = buildService.pageResponses(a, BuildStatus.SUCCESS,
            PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "id")));

        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent()).extracting(BuildResponse::buildNo).containsExactly(1);
        assertThat(page.getContent().get(0).projectSlug()).isEqualTo("svc-page-a");
    }

    @Test
    void recoveryInterruptsRunningAndRequeuesQueued() {
        long runningProject = project("svc-rec-a");
        long queuedProject = project("svc-rec-b");
        Build running = buildService.create(runningProject, BuildRequest.empty());
        buildService.startRunning(running.getId());
        buildService.startStage(running.getId(), StageType.CLONE);
        Build queued = buildService.create(queuedProject, BuildRequest.empty());

        BuildService.RecoveryResult result = buildService.recover();

        assertThat(result.interrupted()).isEqualTo(1);
        assertThat(result.queued()).containsExactly(queued.getId());
        Build recovered = buildService.get(running.getId());
        assertThat(recovered.getStatus()).isEqualTo(BuildStatus.INTERRUPTED);
        assertThat(recovered.getErrorStage()).isEqualTo(StageType.CLONE);
        assertThat(recovered.getErrorMessage()).contains("应用重启");
        assertThat(buildService.stagesOf(running.getId()))
            .filteredOn(stage -> stage.getStage() == StageType.CLONE)
            .extracting(BuildStage::getStatus).containsExactly(StageStatus.FAILED);
    }

    @Test
    void applyArtifactsOnlyWritesProvidedValues() {
        long id = project("svc-artifacts");
        Build build = buildService.create(id, BuildRequest.empty());

        buildService.applyArtifacts(build.getId(), "1.2.0", "abcdef", "init",
            null, null, "target/app.jar");

        Build loaded = buildService.get(build.getId());
        assertThat(loaded.getPomVersion()).isEqualTo("1.2.0");
        assertThat(loaded.getCommitSha()).isEqualTo("abcdef");
        assertThat(loaded.getCommitMessage()).isEqualTo("init");
        assertThat(loaded.getArtifactPath()).isEqualTo("target/app.jar");
        assertThat(loaded.getTagName()).isNull();
    }
}
```

- [ ] **Step 3: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=BuildServiceIT`

Expected: 编译失败（`BuildService` 不存在）。

- [ ] **Step 4: 写三个小类型**

`BuildRunOptions.java`：

```java
package com.local.cicd.build;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** 单次构建的请求级覆盖（目前只有 tagPush）。进程重启后回落到项目设置。 */
@Component
public class BuildRunOptions {

    private final Map<Long, Boolean> tagPushOverrides = new ConcurrentHashMap<>();

    public void putTagPush(long buildId, Boolean value) {
        if (value != null) {
            tagPushOverrides.put(buildId, value);
        }
    }

    public Boolean tagPush(long buildId) {
        return tagPushOverrides.get(buildId);
    }

    public void clear(long buildId) {
        tagPushOverrides.remove(buildId);
    }
}
```

`BuildCancelRegistry.java`：

```java
package com.local.cicd.build;

import com.local.cicd.exec.CommandRunner;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Component;

@Component
public class BuildCancelRegistry {

    private final CommandRunner commandRunner;
    private final Map<Long, AtomicBoolean> flags = new ConcurrentHashMap<>();

    public BuildCancelRegistry(CommandRunner commandRunner) {
        this.commandRunner = commandRunner;
    }

    public static String runKey(long buildId) {
        return "build-" + buildId;
    }

    public void arm(long buildId) {
        flags.computeIfAbsent(buildId, key -> new AtomicBoolean(false));
    }

    public boolean isCancelled(long buildId) {
        AtomicBoolean flag = flags.get(buildId);
        return flag != null && flag.get();
    }

    public void requestCancel(long buildId) {
        flags.computeIfAbsent(buildId, key -> new AtomicBoolean(false)).set(true);
        commandRunner.cancel(runKey(buildId));
    }

    public void clear(long buildId) {
        flags.remove(buildId);
    }
}
```

`BuildExecution.java`：

```java
package com.local.cicd.build;

import com.local.cicd.build.log.FileBuildLog;
import com.local.cicd.pipeline.BuildContext;

public record BuildExecution(BuildContext context, FileBuildLog log) implements AutoCloseable {

    @Override
    public void close() {
        log.close();
    }
}
```

- [ ] **Step 5: 写 DTO**

`dto/BuildRequest.java`：

```java
package com.local.cicd.build.dto;

public record BuildRequest(String branch, String commit, Boolean tagPush) {

    public static BuildRequest empty() {
        return new BuildRequest(null, null, null);
    }
}
```

`dto/StageResponse.java`：

```java
package com.local.cicd.build.dto;

import com.local.cicd.build.BuildStage;
import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import java.time.LocalDateTime;

public record StageResponse(
    StageType stage,
    StageStatus status,
    Integer exitCode,
    String message,
    LocalDateTime startedAt,
    LocalDateTime finishedAt
) {
    public static StageResponse from(BuildStage stage) {
        return new StageResponse(stage.getStage(), stage.getStatus(), stage.getExitCode(),
            stage.getMessage(), stage.getStartedAt(), stage.getFinishedAt());
    }
}
```

`dto/BuildResponse.java`：

```java
package com.local.cicd.build.dto;

import com.local.cicd.build.Build;
import com.local.cicd.build.BuildStatus;
import com.local.cicd.build.StageType;
import com.local.cicd.build.TriggerType;
import java.time.LocalDateTime;
import java.util.List;

public record BuildResponse(
    Long id,
    Long projectId,
    String projectSlug,
    Integer buildNo,
    BuildStatus status,
    TriggerType triggerType,
    String triggerBy,
    String branch,
    String commitSha,
    String commitSubject,
    String pomVersion,
    String tagName,
    String imageRef,
    StageType currentStage,
    StageType errorStage,
    String errorMessage,
    String logPath,
    LocalDateTime startedAt,
    LocalDateTime finishedAt,
    Long durationMs,
    List<StageResponse> stages
) {

    public static BuildResponse of(Build build, List<StageResponse> stages, String projectSlug) {
        return new BuildResponse(
            build.getId(),
            build.getProjectId(),
            projectSlug,
            build.getBuildNo(),
            build.getStatus(),
            build.getTriggerType(),
            build.getTriggerBy(),
            build.getBranch(),
            build.getCommitSha(),
            build.getCommitMessage(),
            build.getPomVersion(),
            build.getTagName(),
            build.getImageRef(),
            build.getCurrentStage(),
            build.getErrorStage(),
            build.getErrorMessage(),
            build.getLogPath(),
            build.getStartedAt(),
            build.getFinishedAt(),
            build.getDurationMs(),
            stages == null ? List.of() : stages);
    }
}
```

- [ ] **Step 6: 写 `BuildService`**

```java
package com.local.cicd.build;

import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.build.dto.BuildResponse;
import com.local.cicd.build.dto.StageResponse;
import com.local.cicd.common.ApiException;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BuildService {

    private static final int MESSAGE_LIMIT = 4000;

    private final BuildRepository builds;
    private final BuildStageRepository stages;
    private final ProjectRepository projects;
    private final BuildRunOptions runOptions;
    private final BuildCancelRegistry cancellations;

    public BuildService(BuildRepository builds, BuildStageRepository stages,
                        ProjectRepository projects, BuildRunOptions runOptions,
                        BuildCancelRegistry cancellations) {
        this.builds = builds;
        this.stages = stages;
        this.projects = projects;
        this.runOptions = runOptions;
        this.cancellations = cancellations;
    }

    @Transactional
    public Build create(long projectId, BuildRequest request) {
        return create(projectId, request, TriggerType.MANUAL, "manual");
    }

    @Transactional
    public Build create(long projectId, BuildRequest request,
                        TriggerType triggerType, String triggerBy) {
        Project project = projects.findByIdForUpdate(projectId)
            .orElseThrow(() -> ApiException.notFound("PROJECT_NOT_FOUND", "项目不存在: " + projectId));
        if (builds.existsByProjectIdAndStatus(projectId, BuildStatus.RUNNING)) {
            throw ApiException.conflict("BUILD_ALREADY_RUNNING",
                "项目 " + project.getSlug() + " 已有构建在运行");
        }
        Build build = new Build();
        build.setProjectId(projectId);
        build.setBuildNo(builds.maxBuildNo(projectId) + 1);
        build.setStatus(BuildStatus.QUEUED);
        build.setTriggerType(triggerType);
        build.setTriggerBy(triggerBy);
        build.setBranch(resolveBranch(project, request.branch()));
        build.setCommitSha(blankToNull(request.commit()));
        Build saved = builds.save(build);

        for (StageType type : StageType.values()) {
            BuildStage stage = new BuildStage();
            stage.setBuildId(saved.getId());
            stage.setStage(type);
            stage.setStatus(StageStatus.PENDING);
            stages.save(stage);
        }
        runOptions.putTagPush(saved.getId(), request.tagPush());
        return saved;
    }

    @Transactional(readOnly = true)
    public Build get(long buildId) {
        return builds.findById(buildId)
            .orElseThrow(() -> ApiException.notFound("BUILD_NOT_FOUND", "构建不存在: " + buildId));
    }

    public Build requireBuild(long buildId) {
        return get(buildId);
    }

    @Transactional(readOnly = true)
    public List<BuildStage> stagesOf(long buildId) {
        return stages.findByBuildIdOrderByIdAsc(buildId);
    }

    @Transactional(readOnly = true)
    public List<StageResponse> stageResponses(long buildId) {
        return stagesOf(buildId).stream().map(StageResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public BuildResponse response(long buildId) {
        Build build = get(buildId);
        String slug = projects.findById(build.getProjectId())
            .map(Project::getSlug).orElse(null);
        return BuildResponse.of(build, stageResponses(buildId), slug);
    }

    @Transactional(readOnly = true)
    public Page<Build> page(Long projectId, BuildStatus status, Pageable pageable) {
        if (projectId != null && status != null) {
            return builds.findByProjectIdAndStatus(projectId, status, pageable);
        }
        if (projectId != null) {
            return builds.findByProjectId(projectId, pageable);
        }
        if (status != null) {
            return builds.findByStatus(status, pageable);
        }
        return builds.findAll(pageable);
    }

    @Transactional(readOnly = true)
    public Page<BuildResponse> pageResponses(Long projectId, BuildStatus status, Pageable pageable) {
        Page<Build> page = page(projectId, status, pageable);
        List<Long> projectIds = page.getContent().stream()
            .map(Build::getProjectId).distinct().toList();
        Map<Long, String> slugs = projects.findAllById(projectIds).stream()
            .collect(Collectors.toMap(Project::getId, Project::getSlug));
        return page.map(build -> BuildResponse.of(build, List.of(), slugs.get(build.getProjectId())));
    }

    @Transactional
    public Build cancel(long buildId) {
        Build build = get(buildId);
        if (build.getStatus().terminal()) {
            throw ApiException.conflict("BUILD_NOT_CANCELLABLE", "构建已结束: " + build.getStatus());
        }
        if (build.getStatus() == BuildStatus.QUEUED) {
            LocalDateTime now = LocalDateTime.now();
            build.setStatus(BuildStatus.CANCELLED);
            build.setErrorMessage("构建在排队阶段被取消");
            build.setFinishedAt(now);
            builds.save(build);
            skipPending(buildId, now);
        } else {
            cancellations.requestCancel(buildId);
        }
        return build;
    }

    @Transactional
    public void startRunning(long buildId) {
        Build build = get(buildId);
        if (build.getStatus() != BuildStatus.QUEUED) {
            return;
        }
        build.setStatus(BuildStatus.RUNNING);
        build.setStartedAt(LocalDateTime.now());
        builds.save(build);
    }

    @Transactional
    public void startStage(long buildId, StageType type) {
        BuildStage stage = stage(buildId, type);
        stage.setStatus(StageStatus.RUNNING);
        stage.setStartedAt(LocalDateTime.now());
        stages.save(stage);

        Build build = get(buildId);
        build.setCurrentStage(type);
        builds.save(build);
    }

    @Transactional
    public void finishStage(long buildId, StageType type, StageStatus status,
                            Integer exitCode, String message) {
        BuildStage stage = stage(buildId, type);
        stage.setStatus(status);
        stage.setExitCode(exitCode);
        stage.setMessage(truncate(message));
        stage.setFinishedAt(LocalDateTime.now());
        stages.save(stage);
    }

    @Transactional
    public void applyArtifacts(long buildId, String pomVersion, String commitSha,
                               String commitSubject, String tagName, String imageRef,
                               String artifactPath) {
        Build build = get(buildId);
        if (pomVersion != null) {
            build.setPomVersion(pomVersion);
        }
        if (commitSha != null) {
            build.setCommitSha(commitSha);
        }
        if (commitSubject != null) {
            build.setCommitMessage(truncateField(commitSubject, 1000));
        }
        if (tagName != null) {
            build.setTagName(tagName);
        }
        if (imageRef != null) {
            build.setImageRef(imageRef);
        }
        if (artifactPath != null) {
            build.setArtifactPath(artifactPath);
        }
        builds.save(build);
    }

    @Transactional
    public void attachLog(long buildId, Path path) {
        Build build = get(buildId);
        build.setLogPath(path.toString());
        builds.save(build);
    }

    /**
     * 预留 tag 名：直接 flush，让 (project_id, tag_name) 唯一键立刻生效，
     * 冲突时抛 DataIntegrityViolationException 交给调用方重试。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reserveTag(long buildId, String tagName) {
        Build build = get(buildId);
        build.setTagName(tagName);
        builds.saveAndFlush(build);
    }

    @Transactional
    public void completeBuild(long buildId, BuildStatus status, StageType errorStage, String message) {
        Build build = get(buildId);
        if (build.getStatus().terminal()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        build.setStatus(status);
        build.setFinishedAt(now);
        if (build.getStartedAt() != null) {
            build.setDurationMs(Duration.between(build.getStartedAt(), now).toMillis());
        }
        if (errorStage != null) {
            build.setErrorStage(errorStage);
            build.setCurrentStage(errorStage);
        }
        if (message != null) {
            build.setErrorMessage(truncate(message));
        }
        builds.save(build);
        skipPending(buildId, now);
    }

    @Transactional
    public RecoveryResult recover() {
        LocalDateTime now = LocalDateTime.now();
        List<Build> running = builds.findByStatus(BuildStatus.RUNNING);
        for (Build build : running) {
            StageType stage = build.getCurrentStage();
            build.setStatus(BuildStatus.INTERRUPTED);
            build.setErrorStage(stage);
            build.setErrorMessage("应用重启，构建在阶段 "
                + (stage == null ? "未知" : stage.name()) + " 中断");
            build.setFinishedAt(now);
            if (build.getStartedAt() != null) {
                build.setDurationMs(Duration.between(build.getStartedAt(), now).toMillis());
            }
            builds.save(build);
            if (stage != null) {
                stages.findByBuildIdAndStage(build.getId(), stage).ifPresent(current -> {
                    current.setStatus(StageStatus.FAILED);
                    current.setMessage("INTERRUPTED: 应用重启");
                    current.setFinishedAt(now);
                    stages.save(current);
                });
            }
            skipPending(build.getId(), now);
        }
        List<Long> queued = builds.findByStatus(BuildStatus.QUEUED).stream()
            .map(Build::getId).toList();
        return new RecoveryResult(running.size(), queued);
    }

    private void skipPending(long buildId, LocalDateTime now) {
        for (BuildStage stage : stages.findByBuildIdAndStatus(buildId, StageStatus.PENDING)) {
            stage.setStatus(StageStatus.SKIPPED);
            stage.setMessage("前序阶段未完成");
            stage.setFinishedAt(now);
            stages.save(stage);
        }
    }

    private BuildStage stage(long buildId, StageType type) {
        return stages.findByBuildIdAndStage(buildId, type)
            .orElseThrow(() -> ApiException.notFound("BUILD_STAGE_NOT_FOUND",
                "阶段不存在: " + buildId + "/" + type));
    }

    private static String resolveBranch(Project project, String requested) {
        if (requested != null && !requested.isBlank()) {
            return requested.trim();
        }
        return blankToDefault(project.getDefaultBranch(), "main");
    }

    private static String blankToDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String truncate(String value) {
        return truncateField(value, MESSAGE_LIMIT);
    }

    private static String truncateField(String value, int limit) {
        if (value == null) {
            return null;
        }
        return value.length() <= limit ? value : value.substring(0, limit);
    }

    public record RecoveryResult(int interrupted, List<Long> queued) {
    }
}
```

注意 `BuildRequest` 只有 `branch/commit/tagPush` 三个字段；`trigger_by` 在 M3 固定写 `manual`，webhook 触发在 M6 会走带 `triggerBy` 的专用入口。

- [ ] **Step 7: 写 `BuildContextFactory`**

```java
package com.local.cicd.build;

import com.local.cicd.build.log.BuildLogFactory;
import com.local.cicd.build.log.FileBuildLog;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.registry.RegistryView;
import org.springframework.stereotype.Component;

@Component
public class BuildContextFactory {

    private final ProjectService projectService;
    private final ProjectSettingsResolver settingsResolver;
    private final RegistryRepository registries;
    private final EffectiveSettingsFactory effectiveFactory;
    private final BuildLogFactory logFactory;
    private final BuildRunOptions runOptions;

    public BuildContextFactory(ProjectService projectService,
                               ProjectSettingsResolver settingsResolver,
                               RegistryRepository registries,
                               EffectiveSettingsFactory effectiveFactory,
                               BuildLogFactory logFactory,
                               BuildRunOptions runOptions) {
        this.projectService = projectService;
        this.settingsResolver = settingsResolver;
        this.registries = registries;
        this.effectiveFactory = effectiveFactory;
        this.logFactory = logFactory;
        this.runOptions = runOptions;
    }

    public BuildExecution create(Build build) {
        Project project = projectService.get(build.getProjectId());
        RegistryView registryView = project.getRegistryId() == null ? null
            : registries.findById(project.getRegistryId())
                .map(registry -> new RegistryView(registry.getHost(), registry.getNamespace()))
                .orElse(null);
        ResolvedProjectSettings settings = settingsResolver.resolve(project, registryView);
        EffectiveSettings effective = effectiveFactory.create(settings, runOptions.tagPush(build.getId()));
        FileBuildLog log = logFactory.open(project, build.getBuildNo());

        BuildContext context = new BuildContext(build.getId(), build.getBuildNo(), project,
            settings, effective, build.getBranch(), build.getCommitSha(), log);
        context.setPomVersion(build.getPomVersion());
        return new BuildExecution(context, log);
    }
}
```

`BuildContext` 在任务 7 创建；本任务先写完 `BuildContextFactory`，在任务 7 的 Step 1 之前编译不过属于预期，任务 7 结束后 `BuildServiceIT` 才整体转绿。

- [ ] **Step 8: 运行确认**

Run: `cd backend && ./mvnw -q test -Dtest=BuildServiceIT`

Expected: 任务 7 完成前编译失败；任务 7 完成后 PASS（8 个用例）。

- [ ] **Step 9: Commit**

```bash
git add backend/src/main/java/com/local/cicd/build backend/src/main/java/com/local/cicd/project/ProjectRepository.java backend/src/test/java/com/local/cicd/build/BuildServiceIT.java
git commit -m "feat: 构建生命周期服务（建单/流转/取消/分页/恢复）"
```

---

### Task 7: 阶段契约与 PipelineRunner

**Files:**
- Create: `backend/src/main/java/com/local/cicd/pipeline/Stage.java`
- Create: `backend/src/main/java/com/local/cicd/pipeline/StageResult.java`
- Create: `backend/src/main/java/com/local/cicd/pipeline/StageException.java`
- Create: `backend/src/main/java/com/local/cicd/pipeline/BuildContext.java`
- Create: `backend/src/main/java/com/local/cicd/pipeline/StageRegistry.java`
- Create: `backend/src/main/java/com/local/cicd/pipeline/BuildPipeline.java`
- Create: `backend/src/main/java/com/local/cicd/pipeline/PipelineRunner.java`
- Create: `backend/src/test/java/com/local/cicd/support/RecordingBuildLog.java`
- Test: `backend/src/test/java/com/local/cicd/pipeline/PipelineRunnerIT.java`

**Interfaces:**
- Consumes: `BuildService`、`BuildContextFactory`、`BuildCancelRegistry`、`BuildExecution`（任务 6）、`BuildLog`（任务 5）
- Produces:
  - `Stage { StageType type(); StageResult run(BuildContext) throws Exception; }`
  - `StageResult(StageStatus status, String message)` + `ok()/ok(String)/warning(String)/skipped(String)`
  - `BuildContext`（字段见共享契约，另加 `effective`）
  - `StageRegistry.find(StageType) : Optional<Stage>`、`implemented() : List<StageType>`
  - `BuildPipeline { void run(long buildId); }`
  - `PipelineRunner implements BuildPipeline`

- [ ] **Step 1: 写 `StageResult`、`StageException`、`Stage`**

```java
package com.local.cicd.pipeline;

import com.local.cicd.build.StageStatus;

public record StageResult(StageStatus status, String message) {

    public static StageResult ok() {
        return new StageResult(StageStatus.SUCCESS, null);
    }

    public static StageResult ok(String message) {
        return new StageResult(StageStatus.SUCCESS, message);
    }

    public static StageResult warning(String message) {
        return new StageResult(StageStatus.WARNING, message);
    }

    public static StageResult skipped(String message) {
        return new StageResult(StageStatus.SKIPPED, message);
    }
}
```

```java
package com.local.cicd.pipeline;

public class StageException extends RuntimeException {

    public StageException(String message) {
        super(message);
    }

    public StageException(String message, Throwable cause) {
        super(message, cause);
    }
}
```

```java
package com.local.cicd.pipeline;

import com.local.cicd.build.StageType;

public interface Stage {

    StageType type();

    StageResult run(BuildContext ctx) throws Exception;
}
```

- [ ] **Step 2: 写 `BuildContext`**

```java
package com.local.cicd.pipeline;

import com.local.cicd.build.EffectiveSettings;
import com.local.cicd.build.log.BuildLog;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import lombok.Getter;
import lombok.Setter;

/** 阶段之间传递产物的可变对象；不要用静态字段或数据库字段传中间结果。 */
@Getter
public class BuildContext {

    private final long buildId;
    private final long buildNo;
    private final Project project;
    private final ResolvedProjectSettings settings;
    private final EffectiveSettings effective;
    private final String triggerBranch;
    private final String triggerCommit;
    private final BuildLog log;
    private final Map<String, String> attributes = new HashMap<>();

    @Setter
    private StageType currentStage;
    @Setter
    private Path workspace;
    @Setter
    private String pomVersion;
    @Setter
    private String commitSha;
    @Setter
    private String commitSubject;
    @Setter
    private String jarPath;
    @Setter
    private String tag;
    @Setter
    private String imageRef;
    @Setter
    private Path deployDir;

    public BuildContext(long buildId, long buildNo, Project project,
                        ResolvedProjectSettings settings, EffectiveSettings effective,
                        String triggerBranch, String triggerCommit, BuildLog log) {
        this.buildId = buildId;
        this.buildNo = buildNo;
        this.project = project;
        this.settings = settings;
        this.effective = effective;
        this.triggerBranch = triggerBranch;
        this.triggerCommit = triggerCommit;
        this.log = log;
    }

    public String get(String key) {
        return attributes.get(key);
    }

    public void put(String key, String value) {
        if (value == null) {
            attributes.remove(key);
        } else {
            attributes.put(key, value);
        }
    }
}
```

`StageType` 需要在这里被导入：`import com.local.cicd.build.StageType;`。

- [ ] **Step 3: 写 `StageRegistry` 与 `BuildPipeline`**

```java
package com.local.cicd.pipeline;

import com.local.cicd.build.StageType;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class StageRegistry {

    private final Map<StageType, Stage> stages = new EnumMap<>(StageType.class);

    public StageRegistry(List<Stage> implementations) {
        for (Stage stage : implementations) {
            Stage previous = stages.put(stage.type(), stage);
            if (previous != null) {
                throw new IllegalStateException("重复的阶段实现: " + stage.type());
            }
        }
    }

    public Optional<Stage> find(StageType type) {
        return Optional.ofNullable(stages.get(type));
    }

    public List<StageType> implemented() {
        return List.copyOf(stages.keySet());
    }
}
```

```java
package com.local.cicd.pipeline;

/** 构建执行器接缝：M3 是进程内实现，将来换独立 worker 只替换这个接口的实现。 */
public interface BuildPipeline {

    void run(long buildId);
}
```

- [ ] **Step 4: 写 `PipelineRunner`**

```java
package com.local.cicd.pipeline;

import com.local.cicd.build.Build;
import com.local.cicd.build.BuildCancelRegistry;
import com.local.cicd.build.BuildContextFactory;
import com.local.cicd.build.BuildExecution;
import com.local.cicd.build.BuildService;
import com.local.cicd.build.BuildStatus;
import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class PipelineRunner implements BuildPipeline {

    private static final Logger log = LoggerFactory.getLogger(PipelineRunner.class);

    private final BuildService buildService;
    private final BuildContextFactory contextFactory;
    private final StageRegistry stageRegistry;
    private final BuildCancelRegistry cancellations;
    private final boolean allowMissingStages;

    public PipelineRunner(BuildService buildService,
                          BuildContextFactory contextFactory,
                          StageRegistry stageRegistry,
                          BuildCancelRegistry cancellations,
                          @Value("${cicd.pipeline.allow-missing-stages:false}") boolean allowMissingStages) {
        this.buildService = buildService;
        this.contextFactory = contextFactory;
        this.stageRegistry = stageRegistry;
        this.cancellations = cancellations;
        this.allowMissingStages = allowMissingStages;
    }

    @Override
    public void run(long buildId) {
        Build build = buildService.requireBuild(buildId);
        if (build.getStatus() != BuildStatus.QUEUED) {
            log.debug("构建 {} 当前状态 {}，跳过执行", buildId, build.getStatus());
            return;
        }
        cancellations.arm(buildId);
        BuildExecution execution = null;
        try {
            execution = contextFactory.create(build);
            BuildContext ctx = execution.context();
            buildService.startRunning(buildId);
            buildService.attachLog(buildId, ctx.getLog().path());
            ctx.getLog().line("构建 #" + ctx.getBuildNo() + " 开始，分支 "
                + nullToDash(ctx.getTriggerBranch()) + "，提交 "
                + nullToDash(ctx.getTriggerCommit()));
            runStages(ctx);
        } catch (RuntimeException e) {
            String message = describe(e);
            if (execution != null) {
                execution.context().getLog().line("流水线异常中止: " + message);
            }
            buildService.completeBuild(buildId, BuildStatus.FAILED, null,
                "流水线异常中止: " + message);
        } finally {
            if (execution != null) {
                execution.close();
            }
            cancellations.clear(buildId);
        }
    }

    private void runStages(BuildContext ctx) {
        long buildId = ctx.getBuildId();
        StageType[] all = StageType.values();

        for (int index = 0; index < all.length; index++) {
            StageType type = all[index];
            if (cancellations.isCancelled(buildId)) {
                ctx.getLog().stage(type, StageStatus.CANCELLED, "构建已取消");
                buildService.completeBuild(buildId, BuildStatus.CANCELLED, type,
                    "构建在阶段 " + type + " 前被取消");
                return;
            }
            buildService.startStage(buildId, type);
            ctx.setCurrentStage(type);

            Optional<Stage> implementation = stageRegistry.find(type);
            if (implementation.isEmpty()) {
                if (!allowMissingStages) {
                    String message = "阶段未注册: " + type + "（检查 Stage Bean 是否被扫描到）";
                    ctx.getLog().stage(type, StageStatus.FAILED, message);
                    buildService.finishStage(buildId, type, StageStatus.FAILED, null, message);
                    buildService.completeBuild(buildId, BuildStatus.FAILED, type, message);
                    return;
                }
                String message = "阶段未在本里程碑实现";
                ctx.getLog().stage(type, StageStatus.SKIPPED, message);
                buildService.finishStage(buildId, type, StageStatus.SKIPPED, null, message);
                continue;
            }

            StageResult result;
            try {
                result = implementation.get().run(ctx);
            } catch (Exception e) {
                Integer exitCode = takeExitCode(ctx);
                String message = describe(e);
                if (cancellations.isCancelled(buildId)) {
                    ctx.getLog().stage(type, StageStatus.CANCELLED, message);
                    buildService.finishStage(buildId, type, StageStatus.CANCELLED, exitCode, message);
                    buildService.completeBuild(buildId, BuildStatus.CANCELLED, type,
                        "构建在阶段 " + type + " 被取消");
                } else {
                    ctx.getLog().stage(type, StageStatus.FAILED, message);
                    buildService.finishStage(buildId, type, StageStatus.FAILED, exitCode, message);
                    buildService.completeBuild(buildId, BuildStatus.FAILED, type, message);
                }
                return;
            }

            Integer exitCode = takeExitCode(ctx);
            StageStatus status = result.status() == null ? StageStatus.SUCCESS : result.status();
            ctx.getLog().stage(type, status, result.message());
            buildService.finishStage(buildId, type, status, exitCode, result.message());
            buildService.applyArtifacts(buildId, ctx.getPomVersion(), ctx.getCommitSha(),
                ctx.getCommitSubject(), ctx.getTag(), ctx.getImageRef(), ctx.getJarPath());

            if (status == StageStatus.FAILED || status == StageStatus.CANCELLED) {
                BuildStatus terminal = status == StageStatus.CANCELLED
                    ? BuildStatus.CANCELLED : BuildStatus.FAILED;
                buildService.completeBuild(buildId, terminal, type, result.message());
                return;
            }
        }

        ctx.getLog().line("全部阶段结束，构建成功");
        buildService.completeBuild(buildId, BuildStatus.SUCCESS, null, null);
    }

    private static Integer takeExitCode(BuildContext ctx) {
        String raw = ctx.getAttributes().remove("exitCode");
        if (raw == null) {
            return null;
        }
        try {
            return Integer.valueOf(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String describe(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    private static String nullToDash(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }
}
```

- [ ] **Step 5: 写内存日志替身**

`support/RecordingBuildLog.java`：

```java
package com.local.cicd.support;

import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import com.local.cicd.build.log.BuildLog;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class RecordingBuildLog implements BuildLog {

    private final Path path;
    private final List<String> lines = new ArrayList<>();

    public RecordingBuildLog() {
        this(Path.of("build.log"));
    }

    public RecordingBuildLog(Path path) {
        this.path = path;
    }

    @Override
    public void line(String text) {
        lines.add(text);
    }

    @Override
    public void stage(StageType type, StageStatus status, String message) {
        lines.add(type + ":" + status + (message == null ? "" : ":" + message));
    }

    @Override
    public Path path() {
        return path;
    }

    public List<String> lines() {
        return List.copyOf(lines);
    }
}
```

- [ ] **Step 6: 写失败测试**

`PipelineRunnerIT.java`：

```java
package com.local.cicd.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.build.Build;
import com.local.cicd.build.BuildCancelRegistry;
import com.local.cicd.build.BuildContextFactory;
import com.local.cicd.build.BuildService;
import com.local.cicd.build.BuildStage;
import com.local.cicd.build.BuildStatus;
import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PipelineRunnerIT extends AbstractIntegrationTest {

    @Autowired
    BuildService buildService;

    @Autowired
    BuildContextFactory contextFactory;

    @Autowired
    BuildCancelRegistry cancellations;

    @Autowired
    ProjectService projectService;

    private long project(String name) {
        return projectService.create(new ProjectRequest(name,
            "https://example.com/" + name + ".git", null, "main", null, null, null,
            false, null, null, null, null, null, null, null, null, false, null)).getId();
    }

    private Build queued(String slug) {
        return buildService.create(project(slug), BuildRequest.empty());
    }

    private PipelineRunner runner(List<Stage> stages) {
        return new PipelineRunner(buildService, contextFactory, new StageRegistry(stages), cancellations, true);
    }

    private List<Stage> allStages(StageAction action) {
        return Arrays.stream(StageType.values())
            .<Stage>map(type -> new FakeStage(type, action))
            .toList();
    }

    private StageStatus statusOf(long buildId, StageType type) {
        return buildService.stagesOf(buildId).stream()
            .filter(stage -> stage.getStage() == type)
            .map(BuildStage::getStatus)
            .findFirst().orElseThrow();
    }

    @Test
    void runsAllStagesAndCompletesSuccessfully() {
        Build build = queued("pipe-ok");

        runner(allStages(ctx -> StageResult.ok())).run(build.getId());

        Build finished = buildService.get(build.getId());
        assertThat(finished.getStatus()).isEqualTo(BuildStatus.SUCCESS);
        assertThat(finished.getStartedAt()).isNotNull();
        assertThat(finished.getFinishedAt()).isNotNull();
        assertThat(finished.getDurationMs()).isNotNull();
        assertThat(buildService.stagesOf(build.getId()))
            .extracting(BuildStage::getStatus).containsOnly(StageStatus.SUCCESS);
        assertThat(Path.of(finished.getLogPath())).exists();
        assertThat(readLog(finished)).contains("[CLONE]");
    }

    @Test
    void stopsAtFailingStageAndSkipsTheRest() {
        Build build = queued("pipe-fail");
        List<Stage> stages = List.of(
            new FakeStage(StageType.CLONE, ctx -> StageResult.ok()),
            new FakeStage(StageType.BUILD, ctx -> {
                throw new StageException("mvn 退出码 1");
            }));

        runner(stages).run(build.getId());

        Build finished = buildService.get(build.getId());
        assertThat(finished.getStatus()).isEqualTo(BuildStatus.FAILED);
        assertThat(finished.getErrorStage()).isEqualTo(StageType.BUILD);
        assertThat(finished.getErrorMessage()).contains("mvn 退出码 1");
        assertThat(statusOf(build.getId(), StageType.CLONE)).isEqualTo(StageStatus.SUCCESS);
        assertThat(statusOf(build.getId(), StageType.BUILD)).isEqualTo(StageStatus.FAILED);
        assertThat(statusOf(build.getId(), StageType.TAG)).isEqualTo(StageStatus.SKIPPED);
        assertThat(statusOf(build.getId(), StageType.DEPLOY)).isEqualTo(StageStatus.SKIPPED);
    }

    @Test
    void warningDoesNotStopPipeline() {
        Build build = queued("pipe-warn");
        List<Stage> stages = List.of(
            new FakeStage(StageType.TAG, ctx -> StageResult.warning("tag 推送失败")));

        runner(stages).run(build.getId());

        assertThat(buildService.get(build.getId()).getStatus()).isEqualTo(BuildStatus.SUCCESS);
        assertThat(statusOf(build.getId(), StageType.TAG)).isEqualTo(StageStatus.WARNING);
        assertThat(statusOf(build.getId(), StageType.PUSH)).isEqualTo(StageStatus.SKIPPED);
    }

    @Test
    void cancelDuringStageMarksBuildCancelled() {
        Build build = queued("pipe-cancel");
        List<Stage> stages = List.of(
            new FakeStage(StageType.CLONE, ctx -> StageResult.ok()),
            new FakeStage(StageType.BUILD, ctx -> {
                cancellations.requestCancel(ctx.getBuildId());
                throw new StageException("命令被终止");
            }));

        runner(stages).run(build.getId());

        assertThat(buildService.get(build.getId()).getStatus()).isEqualTo(BuildStatus.CANCELLED);
        assertThat(statusOf(build.getId(), StageType.BUILD)).isEqualTo(StageStatus.CANCELLED);
        assertThat(statusOf(build.getId(), StageType.TAG)).isEqualTo(StageStatus.SKIPPED);
    }

    @Test
    void recordsExitCodeFromAttributes() {
        Build build = queued("pipe-exit");
        List<Stage> stages = List.of(new FakeStage(StageType.BUILD, ctx -> {
            ctx.getAttributes().put("exitCode", "137");
            throw new StageException("mvn 退出码 137");
        }));

        runner(stages).run(build.getId());

        BuildStage failed = buildService.stagesOf(build.getId()).stream()
            .filter(stage -> stage.getStage() == StageType.BUILD).findFirst().orElseThrow();
        assertThat(failed.getExitCode()).isEqualTo(137);
    }

    @Test
    void skipsUnimplementedStagesWithoutFailing() {
        Build build = queued("pipe-partial");
        List<Stage> stages = List.of(new FakeStage(StageType.CLONE, ctx -> StageResult.ok()));

        runner(stages).run(build.getId());

        assertThat(buildService.get(build.getId()).getStatus()).isEqualTo(BuildStatus.SUCCESS);
        assertThat(statusOf(build.getId(), StageType.CLONE)).isEqualTo(StageStatus.SUCCESS);
        assertThat(statusOf(build.getId(), StageType.IMAGE)).isEqualTo(StageStatus.SKIPPED);
        assertThat(statusOf(build.getId(), StageType.DEPLOY)).isEqualTo(StageStatus.SKIPPED);
    }

    private String readLog(Build build) {
        try {
            return Files.readString(Path.of(build.getLogPath()));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @FunctionalInterface
    interface StageAction {
        StageResult run(BuildContext ctx) throws Exception;
    }

    static final class FakeStage implements Stage {

        private final StageType type;
        private final StageAction action;

        FakeStage(StageType type, StageAction action) {
            this.type = type;
            this.action = action;
        }

        @Override
        public StageType type() {
            return type;
        }

        @Override
        public StageResult run(BuildContext ctx) throws Exception {
            return action.run(ctx);
        }
    }
}
```

- [ ] **Step 7: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=PipelineRunnerIT`

Expected: 编译失败（`StageRegistry` 等不存在）。

- [ ] **Step 8: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=PipelineRunnerIT,BuildServiceIT`

Expected: PASS（14 个用例）。日志文件落在 `${java.io.tmpdir}/cicd-test/logs/{slug}/{buildNo}.log`。

- [ ] **Step 9: Commit**

```bash
git add backend/src/main/java/com/local/cicd/pipeline backend/src/test/java/com/local/cicd/pipeline backend/src/test/java/com/local/cicd/support/RecordingBuildLog.java
git commit -m "feat: 阶段契约、构建上下文与流水线执行器"
```

---

### Task 8: BuildDispatcher（并发上限、项目互斥、启动重入队）

**Files:**
- Create: `backend/src/main/java/com/local/cicd/build/BuildDispatcher.java`
- Create: `backend/src/test/java/com/local/cicd/support/TestAwait.java`
- Test: `backend/src/test/java/com/local/cicd/build/BuildDispatcherIT.java`

**Interfaces:**
- Consumes: `BuildPipeline`（任务 7）、`BuildService`（任务 6）、`CicdProperties.maxConcurrentBuilds()`
- Produces:
  - `BuildDispatcher.enqueue(long buildId)`
  - `BuildDispatcher.recover()`（`ApplicationReadyEvent` 自动调用一次）
  - `BuildDispatcher.pendingCount() : int`（测试用）
  - `TestAwait.until(Duration, Supplier<Boolean>)`

- [ ] **Step 1: 写等待工具**

`support/TestAwait.java`：

```java
package com.local.cicd.support;

import java.time.Duration;
import java.util.function.BooleanSupplier;

public final class TestAwait {

    private TestAwait() {
    }

    public static void until(Duration timeout, BooleanSupplier condition) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("等待被中断", e);
            }
        }
        throw new AssertionError("等待超时: " + timeout);
    }
}
```

- [ ] **Step 2: 写失败测试**

`BuildDispatcherIT.java`：

```java
package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.pipeline.BuildPipeline;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.support.TestAwait;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

@SpringBootTest(properties = "cicd.dispatch.enabled=true")
@Import(BuildDispatcherIT.FakePipelineConfig.class)
class BuildDispatcherIT extends AbstractIntegrationTest {

    @Autowired
    BuildDispatcher dispatcher;

    @Autowired
    BuildService buildService;

    @Autowired
    ProjectService projectService;

    @Autowired
    FakePipeline pipeline;

    private long project(String name) {
        return projectService.create(new ProjectRequest(name,
            "https://example.com/" + name + ".git", null, "main", null, null, null,
            false, null, null, null, null, null, null, null, null, false, null)).getId();
    }

    @Test
    void respectsGlobalConcurrencyLimitAndProjectMutex() {
        long a = project("disp-a");
        long b = project("disp-b");
        long c = project("disp-c");
        List<Long> ids = List.of(
            buildService.create(a, BuildRequest.empty()).getId(),
            buildService.create(a, BuildRequest.empty()).getId(),
            buildService.create(b, BuildRequest.empty()).getId(),
            buildService.create(c, BuildRequest.empty()).getId());

        ids.forEach(dispatcher::enqueue);
        TestAwait.until(Duration.ofSeconds(30), () -> pipeline.executed.size() == 4);

        assertThat(pipeline.maxGlobal.get()).isLessThanOrEqualTo(2);
        assertThat(pipeline.maxPerProject.get()).isEqualTo(1);
        assertThat(pipeline.executed).containsExactlyInAnyOrderElementsOf(ids);
    }

    @Test
    void recoveryInterruptsRunningAndRunsRequeuedBuild() {
        long runningProject = project("disp-rec-a");
        long queuedProject = project("disp-rec-b");
        Build running = buildService.create(runningProject, BuildRequest.empty());
        buildService.startRunning(running.getId());
        buildService.startStage(running.getId(), StageType.CLONE);
        Build queued = buildService.create(queuedProject, BuildRequest.empty());

        dispatcher.recover();

        assertThat(buildService.get(running.getId()).getStatus()).isEqualTo(BuildStatus.INTERRUPTED);
        TestAwait.until(Duration.ofSeconds(20), () -> pipeline.executed.contains(queued.getId()));
    }

    @TestConfiguration
    static class FakePipelineConfig {

        @Bean
        @Primary
        FakePipeline fakePipeline(BuildRepository builds) {
            return new FakePipeline(builds);
        }
    }

    static class FakePipeline implements BuildPipeline {

        private final BuildRepository builds;
        private final AtomicInteger running = new AtomicInteger();
        final AtomicInteger maxGlobal = new AtomicInteger();
        final AtomicInteger maxPerProject = new AtomicInteger();
        final Map<Long, AtomicInteger> projectRunning = new ConcurrentHashMap<>();
        final Set<Long> executed = ConcurrentHashMap.newKeySet();

        FakePipeline(BuildRepository builds) {
            this.builds = builds;
        }

        @Override
        public void run(long buildId) {
            long projectId = builds.findById(buildId).orElseThrow().getProjectId();
            int globalNow = running.incrementAndGet();
            maxGlobal.accumulateAndGet(globalNow, Math::max);
            int projectNow = projectRunning
                .computeIfAbsent(projectId, key -> new AtomicInteger()).incrementAndGet();
            maxPerProject.accumulateAndGet(projectNow, Math::max);
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                projectRunning.get(projectId).decrementAndGet();
                running.decrementAndGet();
            }
            builds.findById(buildId).ifPresent(build -> {
                build.setStatus(BuildStatus.SUCCESS);
                builds.save(build);
            });
            executed.add(buildId);
        }
    }
}
```

- [ ] **Step 3: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=BuildDispatcherIT`

Expected: 编译失败（`BuildDispatcher` 不存在）。

- [ ] **Step 4: 写 `BuildDispatcher`**

```java
package com.local.cicd.build;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.pipeline.BuildPipeline;
import java.util.ArrayList;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * 调度器：全局最多 maxConcurrentBuilds 个 RUNNING，同一项目同时只允许一个。
 * 队列本身存在数据库（status=QUEUED），这里的内存队列只是「待唤醒集合」。
 */
@Service
public class BuildDispatcher {

    private static final Logger log = LoggerFactory.getLogger(BuildDispatcher.class);

    private final BuildRepository builds;
    private final BuildService buildService;
    private final BuildPipeline pipeline;
    private final Semaphore permits;
    private final ExecutorService workers;
    private final Set<Long> activeProjects = ConcurrentHashMap.newKeySet();
    private final Queue<Long> pending = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean draining = new AtomicBoolean();
    private final boolean enabled;

    public BuildDispatcher(CicdProperties properties,
                           BuildRepository builds,
                           BuildService buildService,
                           BuildPipeline pipeline,
                           @Value("${cicd.dispatch.enabled:true}") boolean enabled) {
        this.builds = builds;
        this.buildService = buildService;
        this.pipeline = pipeline;
        this.enabled = enabled;
        int concurrency = properties.maxConcurrentBuildsOrDefault();
        this.permits = new Semaphore(concurrency);
        this.workers = Executors.newFixedThreadPool(concurrency, runnable -> {
            Thread thread = new Thread(runnable, "cicd-build-worker");
            thread.setDaemon(true);
            return thread;
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        recover();
    }

    public void recover() {
        BuildService.RecoveryResult result = buildService.recover();
        pending.addAll(result.queued());
        log.info("启动恢复：{} 个构建置 INTERRUPTED，{} 个重新入队",
            result.interrupted(), result.queued().size());
        drain();
    }

    public void enqueue(long buildId) {
        pending.add(buildId);
        drain();
    }

    public int pendingCount() {
        return pending.size();
    }

    private void drain() {
        if (!enabled) {
            return;
        }
        if (!draining.compareAndSet(false, true)) {
            return;
        }
        try {
            boolean progressed = true;
            while (progressed) {
                progressed = false;
                for (Long buildId : new ArrayList<>(pending)) {
                    Build build = builds.findById(buildId).orElse(null);
                    if (build == null || build.getStatus() != BuildStatus.QUEUED) {
                        pending.remove(buildId);
                        continue;
                    }
                    long projectId = build.getProjectId();
                    if (activeProjects.contains(projectId)) {
                        continue;
                    }
                    if (!permits.tryAcquire()) {
                        continue;
                    }
                    if (!activeProjects.add(projectId)) {
                        permits.release();
                        continue;
                    }
                    if (!pending.remove(buildId)) {
                        activeProjects.remove(projectId);
                        permits.release();
                        continue;
                    }
                    progressed = true;
                    workers.submit(() -> execute(buildId, projectId));
                }
            }
        } finally {
            draining.set(false);
        }
    }

    private void execute(long buildId, long projectId) {
        try {
            pipeline.run(buildId);
        } catch (Exception e) {
            log.error("构建 {} 执行异常", buildId, e);
            try {
                buildService.completeBuild(buildId, BuildStatus.FAILED, null,
                    "执行器异常: " + e.getMessage());
            } catch (Exception ignored) {
                log.warn("构建 {} 异常收尾失败", buildId, ignored);
            }
        } finally {
            activeProjects.remove(projectId);
            permits.release();
            drain();
        }
    }
}
```

- [ ] **Step 5: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=BuildDispatcherIT`

Expected: PASS（2 个用例）。若并发断言偶发失败，先确认 `application-test.yml` 里 `max-concurrent-builds` 是 2，且没有别的测试类把 `dispatch.enabled` 打开后共享同一个 Spring 上下文。

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/java/com/local/cicd/build/BuildDispatcher.java backend/src/test/java/com/local/cicd/build/BuildDispatcherIT.java backend/src/test/java/com/local/cicd/support/TestAwait.java
git commit -m "feat: 构建调度器（全局并发、项目互斥、启动恢复）"
```

---

### Task 9: CloneStage 与 MavenBuildStage

**Files:**
- Create: `backend/src/main/java/com/local/cicd/exec/ShellCommand.java`
- Create: `backend/src/main/java/com/local/cicd/exec/CommandLineTokenizer.java`
- Create: `backend/src/main/java/com/local/cicd/build/GitAuthProvider.java`
- Create: `backend/src/main/java/com/local/cicd/pipeline/stage/CloneStage.java`
- Create: `backend/src/main/java/com/local/cicd/pipeline/stage/JarResolver.java`
- Create: `backend/src/main/java/com/local/cicd/pipeline/stage/MavenBuildStage.java`
- Modify: `backend/src/main/java/com/local/cicd/exec/CommandRunner.java`
- Modify: `backend/src/main/java/com/local/cicd/exec/ProcessCommandRunner.java`
- Modify: `backend/src/test/java/com/local/cicd/exec/ProcessCommandRunnerTest.java`
- Test: `backend/src/test/java/com/local/cicd/exec/CommandLineTokenizerTest.java`
- Test: `backend/src/test/java/com/local/cicd/pipeline/stage/JarResolverTest.java`
- Test: `backend/src/test/java/com/local/cicd/pipeline/stage/MavenBuildStageTest.java`
- Test: `backend/src/test/java/com/local/cicd/pipeline/stage/CloneStageIT.java`

**Interfaces:**
- Consumes: `GitService.prepareWorkspace`、`CommandResolver`（M2）、`ConfigOutputService`/`VariableService`/`RendererRegistry`/`PathGuard`（M1）、`BuildCancelRegistry.runKey`（任务 6）
- Produces:
  - `CommandRunner.run(String runKey, CommandSpec, OutputSink) : CommandResult`、`CommandRunner.cancel(String runKey)`
  - `ShellCommand.argv(String commandLine) : List<String>`
  - `CommandLineTokenizer.split(String) : List<String>`
  - `GitAuthProvider.forProject(Project) : GitAuth`
  - `CloneStage`（`StageType.CLONE`，写 `workspace/pomVersion/commitSha/commitSubject`，渲染 `anchor=BUILD` 配置）
  - `JarResolver.resolve(Path workspace, String modulePath, String glob) : String`
  - `MavenBuildStage`（`StageType.BUILD`，超时 30 分钟，写 `jarPath` 与 `exitCode`）

- [ ] **Step 1: 在 `CommandRunner` 上加取消能力**

`CommandRunner.java` 改为：

```java
package com.local.cicd.exec;

public interface CommandRunner {

    CommandResult run(CommandSpec spec, OutputSink sink);

    /**
     * 带 runKey 的执行：同一个 key 的进程会被登记，cancel(key) 可直接终止整棵进程树。
     * runKey 为 null 时等价于不带 key。
     */
    CommandResult run(String runKey, CommandSpec spec, OutputSink sink);

    /** 终止该 runKey 下正在运行的进程；不存在时是空操作。 */
    void cancel(String runKey);
}
```

- [ ] **Step 2: 写失败测试**

`ProcessCommandRunnerTest` 追加三个用例（原 5 个保留）：

```java
    @Test
    void cancelKillsRunningProcessByRunKey() throws Exception {
        java.util.concurrent.CompletableFuture<CommandResult> future =
            java.util.concurrent.CompletableFuture.supplyAsync(() -> runner.run("build-7", slowSpec(), line -> { }));

        org.assertj.core.api.Assertions.assertThat(awaitRegistered(runner, "build-7")).isTrue();

        runner.cancel("build-7");
        CommandResult result = future.get(20, java.util.concurrent.TimeUnit.SECONDS);

        assertThat(result.success()).isFalse();
        assertThat(result.timedOut()).isFalse();
    }

    @Test
    void cancelOfUnknownRunKeyIsNoOp() {
        runner.cancel("never-started");
    }

    @org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    @Test
    void runsBatchFileOnWindows() throws Exception {
        Path script = java.nio.file.Files.createTempFile("cicd-stub-", ".cmd");
        java.nio.file.Files.writeString(script, "@echo off\r\necho from-batch\r\nexit /b 0\r\n");

        CommandResult result = runner.run(CommandSpec.of(Path.of("."), script.toString()), line -> { });

        assertThat(result.success()).isTrue();
        assertThat(result.output()).contains("from-batch");
    }

    private CommandSpec slowSpec() {
        return (WINDOWS
            ? CommandSpec.of(Path.of("."), "cmd.exe", "/c", "ping -n 20 127.0.0.1 >nul")
            : CommandSpec.of(Path.of("."), "sh", "-c", "sleep 20"))
            .withTimeout(Duration.ofMinutes(2));
    }

    private boolean awaitRegistered(ProcessCommandRunner runner, String runKey) {
        for (int i = 0; i < 200; i++) {
            if (runner.registeredProcesses() > 0) {
                return true;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }
```

`registeredProcesses()` 是 `ProcessCommandRunner` 上给测试用的只读探针（返回当前登记数），不放进接口。

`CommandLineTokenizerTest.java`：

```java
package com.local.cicd.exec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class CommandLineTokenizerTest {

    @Test
    void splitsOnWhitespace() {
        assertThat(CommandLineTokenizer.split("mvn -B clean package"))
            .containsExactly("mvn", "-B", "clean", "package");
    }

    @Test
    void keepsQuotedSegmentsTogether() {
        assertThat(CommandLineTokenizer.split("\"C:/Program Files/mvn\" -pl \"service a\" clean"))
            .containsExactly("C:/Program Files/mvn", "-pl", "service a", "clean");
    }

    @Test
    void collapsesConsecutiveSpaces() {
        assertThat(CommandLineTokenizer.split("  mvn   -B   clean  "))
            .containsExactly("mvn", "-B", "clean");
    }

    @Test
    void rejectsUnbalancedQuotes() {
        assertThatThrownBy(() -> CommandLineTokenizer.split("mvn \"-Dx=1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("引号");
    }
}
```

`JarResolverTest.java`：

```java
package com.local.cicd.pipeline.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.pipeline.StageException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JarResolverTest {

    @TempDir
    Path workspace;

    private final JarResolver resolver = new JarResolver();

    @Test
    void findsSingleJarRelativeToModule() throws Exception {
        Files.createDirectories(workspace.resolve("service-a/target"));
        Files.writeString(workspace.resolve("service-a/target/app-1.0.0.jar"), "x");

        String path = resolver.resolve(workspace, "service-a", "target/*.jar");

        assertThat(path).isEqualTo("service-a/target/app-1.0.0.jar");
    }

    @Test
    void excludesSourcesJavadocAndOriginal() throws Exception {
        Path target = workspace.resolve("target");
        Files.createDirectories(target);
        Files.writeString(target.resolve("app.jar"), "x");
        Files.writeString(target.resolve("app-sources.jar"), "x");
        Files.writeString(target.resolve("app-javadoc.jar"), "x");
        Files.writeString(target.resolve("app.jar.original"), "x");

        assertThat(resolver.resolve(workspace, null, "target/*.jar")).isEqualTo("target/app.jar");
    }

    @Test
    void failsWhenNothingMatched() throws Exception {
        Files.createDirectories(workspace.resolve("target"));

        assertThatThrownBy(() -> resolver.resolve(workspace, null, "target/*.jar"))
            .isInstanceOf(StageException.class)
            .hasMessageContaining("未匹配到");
    }

    @Test
    void failsWithCandidatesWhenMultipleMatched() throws Exception {
        Path target = workspace.resolve("target");
        Files.createDirectories(target);
        Files.writeString(target.resolve("app.jar"), "x");
        Files.writeString(target.resolve("admin.jar"), "x");

        assertThatThrownBy(() -> resolver.resolve(workspace, null, "target/*.jar"))
            .isInstanceOf(StageException.class)
            .hasMessageContaining("多个 jar")
            .hasMessageContaining("admin.jar")
            .hasMessageContaining("app.jar");
    }
}
```

`MavenBuildStageTest.java`：

```java
package com.local.cicd.pipeline.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.build.EffectiveSettings;
import com.local.cicd.build.StageType;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandRunner;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.exec.OutputSink;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.StageException;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.support.RecordingBuildLog;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MavenBuildStageTest {

    @TempDir
    Path workspace;

    private final RecordingCommandRunner runner = new RecordingCommandRunner();
    private final MavenBuildStage stage = new MavenBuildStage(runner,
        new CommandResolver(new ToolProperties(null, null, null)), new JarResolver());

    private BuildContext context(String customCommand, String modulePath) throws Exception {
        Project project = new Project();
        project.setId(1L);
        project.setName("Demo");
        project.setSlug("demo");
        project.setRepoUrl("https://example.com/demo.git");
        project.setBuildCommand(customCommand);
        project.setModulePath(modulePath);

        ResolvedProjectSettings settings = new ProjectSettingsResolver().resolve(project, null);
        EffectiveSettings effective = new EffectiveSettings(settings.slug(), settings.branch(),
            settings.buildCommand(), settings.jarGlob(), settings.modulePath(),
            settings.dockerfilePath(), settings.composeFileName(), settings.imageRepo(),
            settings.tagPushEnabled(), settings.deployEnabled(), settings.envName(),
            ZoneId.of("Asia/Shanghai"), workspace.getParent(), 2, 30, 5);

        BuildContext ctx = new BuildContext(9L, 3L, project, settings, effective,
            "main", null, new RecordingBuildLog(workspace.resolve("3.log")));
        ctx.setWorkspace(workspace);
        return ctx;
    }

    @Test
    void defaultCommandUsesConfiguredMavenAndModuleFlags() throws Exception {
        BuildContext ctx = context(null, "service-a");
        runner.result = success();

        stage.run(ctx);

        assertThat(runner.lastRunKey).isEqualTo("build-9");
        assertThat(runner.last.argv().get(0))
            .isEqualTo(new CommandResolver(new ToolProperties(null, null, null)).mvn());
        assertThat(runner.last.argv()).contains("-pl", "service-a", "-am", "clean", "package");
        assertThat(runner.last.timeout()).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void customCommandGoesThroughShell() throws Exception {
        BuildContext ctx = context("mvn -B verify -Pprod", null);
        runner.result = success();

        stage.run(ctx);

        String first = runner.last.argv().get(0);
        assertThat(first).isIn("cmd.exe", "sh");
        assertThat(runner.last.argv().get(runner.last.argv().size() - 1))
            .isEqualTo("mvn -B verify -Pprod");
    }

    @Test
    void resolvesArtifactIntoContext() throws Exception {
        BuildContext ctx = context(null, null);
        Files.createDirectories(workspace.resolve("target"));
        Files.writeString(workspace.resolve("target/app-1.0.0.jar"), "x");
        runner.result = success();

        stage.run(ctx);

        assertThat(ctx.getJarPath()).isEqualTo("target/app-1.0.0.jar");
    }

    @Test
    void recordsExitCodeAndFailsOnNonZero() throws Exception {
        BuildContext ctx = context(null, null);
        runner.result = new CommandResult(2, false, Duration.ofSeconds(1), "boom");

        assertThatThrownBy(() -> stage.run(ctx))
            .isInstanceOf(StageException.class)
            .hasMessageContaining("退出码 2");
        assertThat(ctx.getAttributes().get("exitCode")).isEqualTo("2");
    }

    @Test
    void reportsTimeout() throws Exception {
        BuildContext ctx = context(null, null);
        runner.result = new CommandResult(1, true, Duration.ofMinutes(30), "");

        assertThatThrownBy(() -> stage.run(ctx))
            .isInstanceOf(StageException.class)
            .hasMessageContaining("TIMEOUT after 30m");
    }

    @Test
    void typeIsBuild() {
        assertThat(stage.type()).isEqualTo(StageType.BUILD);
    }

    private CommandResult success() {
        return new CommandResult(0, false, Duration.ofSeconds(1), "");
    }

    static final class RecordingCommandRunner implements CommandRunner {

        CommandSpec last;
        String lastRunKey;
        CommandResult result = new CommandResult(0, false, Duration.ZERO, "");

        @Override
        public CommandResult run(CommandSpec spec, OutputSink sink) {
            return run(null, spec, sink);
        }

        @Override
        public CommandResult run(String runKey, CommandSpec spec, OutputSink sink) {
            this.lastRunKey = runKey;
            this.last = spec;
            return result;
        }

        @Override
        public void cancel(String runKey) {
            // 单测不涉及真实进程
        }
    }
}
```

`CloneStageIT.java`：

```java
package com.local.cicd.pipeline.stage;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.build.EffectiveSettings;
import com.local.cicd.build.EffectiveSettingsFactory;
import com.local.cicd.build.StageStatus;
import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigFormat;
import com.local.cicd.config.ConfigOutputService;
import com.local.cicd.config.dto.ConfigOutputRequest;
import com.local.cicd.git.GitService;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.StageResult;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.support.GitFixture;
import com.local.cicd.support.RecordingBuildLog;
import com.local.cicd.variable.VariableService;
import com.local.cicd.variable.dto.VariableRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CloneStageIT extends AbstractIntegrationTest {

    @Autowired
    CloneStage stage;

    @Autowired
    ProjectService projectService;

    @Autowired
    ProjectSettingsResolver settingsResolver;

    @Autowired
    EffectiveSettingsFactory effectiveFactory;

    @Autowired
    ConfigOutputService configOutputService;

    @Autowired
    VariableService variableService;

    @Autowired
    GitService gitService;

    @Test
    void clonesAndRendersBuildAnchorOutputs() throws Exception {
        try (GitFixture fixture = GitFixture.create("2.3.1")) {
            Project project = projectService.create(new ProjectRequest("Clone Demo",
                fixture.remote.toString(), null, "main", null, null, null,
                false, null, null, null, null, null, null, null, null, false, null));
            variableService.upsert(project.getId(),
                new VariableRequest("spring.datasource.url", "jdbc:mysql://db/x", false, null));
            configOutputService.create(project.getId(), new ConfigOutputRequest(
                "prod-yml", ConfigFormat.YML, ConfigAnchor.BUILD,
                "src/main/resources/application-prod.yml", null, true, 0));

            Project loaded = projectService.get(project.getId());
            ResolvedProjectSettings settings = settingsResolver.resolve(loaded, null);
            EffectiveSettings effective = effectiveFactory.create(settings);
            BuildContext ctx = new BuildContext(1L, 1L, loaded, settings, effective,
                "main", null, new RecordingBuildLog());

            StageResult result = stage.run(ctx);

            assertThat(result.status()).isEqualTo(StageStatus.SUCCESS);
            assertThat(ctx.getPomVersion()).isEqualTo("2.3.1");
            assertThat(ctx.getCommitSha()).isEqualTo(fixture.headSha());
            assertThat(ctx.getCommitSubject()).isEqualTo("init fixture");
            assertThat(ctx.getWorkspace().resolve("pom.xml")).exists();

            Path rendered = ctx.getWorkspace().resolve("src/main/resources/application-prod.yml");
            assertThat(rendered).exists();
            assertThat(Files.readString(rendered))
                .contains("spring:").contains("jdbc:mysql://db/x");
        }
    }

    @Test
    void failsFastWhenRepoIsUnreachable() throws Exception {
        Project project = projectService.create(new ProjectRequest("Clone Broken",
            "file:///definitely-not-a-repo.git", null, "main", null, null, null,
            false, null, null, null, null, null, null, null, null, false, null));
        ResolvedProjectSettings settings = settingsResolver.resolve(project, null);
        BuildContext ctx = new BuildContext(2L, 1L, project, settings, effectiveFactory.create(settings),
            "main", null, new RecordingBuildLog());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> stage.run(ctx))
            .isInstanceOf(com.local.cicd.git.GitException.class);
    }

    @Test
    void usesRealRemoteAfterClone() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            Project project = projectService.create(new ProjectRequest("Clone Remote",
                fixture.remote.toString(), null, "main", null, null, null,
                false, null, null, null, null, null, null, null, null, false, null));
            ResolvedProjectSettings settings = settingsResolver.resolve(project, null);
            BuildContext ctx = new BuildContext(3L, 4L, project, settings, effectiveFactory.create(settings),
                "main", null, new RecordingBuildLog());

            stage.run(ctx);

            assertThat(gitService.identity(ctx.getWorkspace())).isNotNull();
            String remote = new String(new ProcessBuilder("git", "-C",
                ctx.getWorkspace().toString(), "remote", "get-url", "origin")
                .start().getInputStream().readAllBytes());
            assertThat(remote.trim()).isEqualTo(fixture.remote.toString());
        }
    }
}
```

注意第三个用例 `CloneStage` 会用 `ctx.getBuildNo()` 作为工作区号（4），与 M2 的 `workspaces/{slug}/{buildNo}` 约定一致。

- [ ] **Step 3: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=CommandLineTokenizerTest,JarResolverTest,MavenBuildStageTest,CloneStageIT,ProcessCommandRunnerTest`

Expected: 编译失败。

- [ ] **Step 4: 改 `ProcessCommandRunner`**

整体替换为：

```java
package com.local.cicd.exec;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

@Component
public class ProcessCommandRunner implements CommandRunner {

    private static final Set<String> ENV_ALLOWLIST = Set.of(
        "PATH", "PATHEXT", "SystemRoot", "windir", "SystemDrive",
        "TEMP", "TMP", "HOME", "USERPROFILE",
        "JAVA_HOME", "MAVEN_OPTS",
        "DOCKER_HOST", "DOCKER_CONFIG", "LANG", "LC_ALL");

    private static final int MAX_CAPTURE_CHARS = 256 * 1024;
    private static final Duration GRACEFUL_KILL_WAIT = Duration.ofSeconds(5);

    /** runKey → 进程，供 cancel(runKey) 使用。 */
    private final Map<String, Process> running = new ConcurrentHashMap<>();

    @Override
    public CommandResult run(CommandSpec spec, OutputSink sink) {
        return execute(null, spec, sink);
    }

    @Override
    public CommandResult run(String runKey, CommandSpec spec, OutputSink sink) {
        return execute(runKey, spec, sink);
    }

    @Override
    public void cancel(String runKey) {
        if (runKey == null) {
            return;
        }
        Process process = running.get(runKey);
        if (process != null) {
            killTree(process);
        }
    }

    /** 测试探针：当前登记的进程数。 */
    public int registeredProcesses() {
        return running.size();
    }

    private CommandResult execute(String runKey, CommandSpec spec, OutputSink sink) {
        Instant start = Instant.now();
        StringBuilder captured = new StringBuilder();

        ProcessBuilder builder = new ProcessBuilder(effectiveArgv(spec.argv()));
        builder.directory(spec.workDir().toFile());
        builder.redirectErrorStream(true);
        builder.environment().clear();
        Map<String, String> parent = System.getenv();
        for (String key : ENV_ALLOWLIST) {
            String value = parent.get(key);
            if (value != null) {
                builder.environment().put(key, value);
            }
        }
        builder.environment().putAll(spec.env());
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");

        Process process;
        try {
            process = builder.start();
        } catch (Exception e) {
            throw new CommandExecutionException(
                "命令启动失败: " + String.join(" ", spec.argv()), e);
        }

        if (runKey != null) {
            running.put(runKey, process);
        }
        try {
            Thread reader = new Thread(() -> pump(process, sink, captured),
                "cmd-output-" + process.pid());
            reader.setDaemon(true);
            reader.start();

            boolean finished = process.waitFor(spec.timeout().toMillis(), TimeUnit.MILLISECONDS);
            boolean timedOut = false;
            if (!finished) {
                timedOut = true;
                killTree(process);
            }
            process.waitFor();
            reader.join(GRACEFUL_KILL_WAIT.toMillis());

            String output = captured.length() > MAX_CAPTURE_CHARS
                ? captured.substring(0, MAX_CAPTURE_CHARS) + "\n…(truncated)"
                : captured.toString();

            return new CommandResult(process.exitValue(), timedOut,
                Duration.between(start, Instant.now()), output);
        } catch (Exception e) {
            throw new CommandExecutionException(
                "命令执行失败: " + String.join(" ", spec.argv()), e);
        } finally {
            if (runKey != null) {
                running.remove(runKey, process);
            }
        }
    }

    /** Windows 无法直接 CreateProcess 一个 .cmd/.bat，必须交给 cmd.exe。 */
    private static List<String> effectiveArgv(List<String> argv) {
        String first = argv.get(0).toLowerCase(Locale.ROOT);
        boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
        if (windows && (first.endsWith(".cmd") || first.endsWith(".bat"))) {
            List<String> wrapped = new ArrayList<>();
            wrapped.add("cmd.exe");
            wrapped.add("/c");
            wrapped.addAll(argv);
            return wrapped;
        }
        return argv;
    }

    private static void pump(Process process, OutputSink sink, StringBuilder captured) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            StringBuilder line = new StringBuilder();
            int ch;
            while ((ch = reader.read()) != -1) {
                if (ch == '\n' || ch == '\r') {
                    flushLine(line, sink, captured);
                } else {
                    line.append((char) ch);
                }
            }
            flushLine(line, sink, captured);
        } catch (Exception ignored) {
            // 进程被杀时管道会提前关闭，属于预期
        }
    }

    private static void flushLine(StringBuilder line, OutputSink sink, StringBuilder captured) {
        if (line.length() == 0) {
            return;
        }
        String text = line.toString();
        line.setLength(0);
        if (captured.length() < MAX_CAPTURE_CHARS) {
            captured.append(text).append('\n');
        }
        sink.accept(text);
    }

    private static void killTree(Process process) {
        process.descendants().forEach(ProcessHandle::destroy);
        process.destroy();
        try {
            if (!process.waitFor(GRACEFUL_KILL_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
    }
}
```

改动点（写进 commit message 也行）：

1. 新增 `running` 登记表与 `runKey` 版本 `run`；2 参数版本委托给它，null key 不登记。
2. 新增 `cancel(runKey)`：直接走 `killTree`，被取消的进程以非零退出码返回、`timedOut=false`，由 `PipelineRunner` 依据取消标志判定 `CANCELLED`。
3. 新增 `effectiveArgv`：Windows 下 `.cmd`/`.bat` 自动包一层 `cmd.exe /c`（`mvn.cmd` 与测试 stub 都靠它）。
4. `finally` 里 `running.remove(runKey, process)`，避免进程泄漏与误杀。

- [ ] **Step 5: 写 `ShellCommand` 与 `CommandLineTokenizer`**

`ShellCommand.java`：

```java
package com.local.cicd.exec;

import java.util.List;
import java.util.Locale;

/**
 * 唯一允许出现 shell 包装的地方：用户在项目设置里显式填写的自定义构建命令。
 * 内置命令一律走 argv，不经过这里。
 */
public final class ShellCommand {

    private ShellCommand() {
    }

    public static List<String> argv(String commandLine) {
        if (commandLine == null || commandLine.isBlank()) {
            throw new IllegalArgumentException("自定义命令不能为空");
        }
        String command = commandLine.trim();
        boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
        return windows
            ? List.of("cmd.exe", "/c", command)
            : List.of("sh", "-c", command);
    }
}
```

`CommandLineTokenizer.java`：

```java
package com.local.cicd.exec;

import java.util.ArrayList;
import java.util.List;

public final class CommandLineTokenizer {

    private CommandLineTokenizer() {
    }

    /** 把默认构建命令切成 argv；支持成对单/双引号，不处理转义（Maven 参数不需要）。 */
    public static List<String> split(String commandLine) {
        if (commandLine == null || commandLine.isBlank()) {
            throw new IllegalArgumentException("命令不能为空");
        }
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingle = false;
        boolean inDouble = false;

        for (int index = 0; index < commandLine.length(); index++) {
            char ch = commandLine.charAt(index);
            if (ch == '\'' && !inDouble) {
                inSingle = !inSingle;
                continue;
            }
            if (ch == '"' && !inSingle) {
                inDouble = !inDouble;
                continue;
            }
            if (Character.isWhitespace(ch) && !inSingle && !inDouble) {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                continue;
            }
            current.append(ch);
        }

        if (inSingle || inDouble) {
            throw new IllegalArgumentException("命令缺少闭合引号: " + commandLine);
        }
        if (current.length() > 0) {
            tokens.add(current.toString());
        }
        return tokens;
    }
}
```

- [ ] **Step 6: 写 `GitAuthProvider` 与 `CloneStage`**

`GitAuthProvider.java`：

```java
package com.local.cicd.build;

import com.local.cicd.common.SecretCipher;
import com.local.cicd.git.GitAuth;
import com.local.cicd.project.Project;
import com.local.cicd.registry.CredentialRepository;
import org.springframework.stereotype.Component;

@Component
public class GitAuthProvider {

    private final CredentialRepository credentials;
    private final SecretCipher cipher;

    public GitAuthProvider(CredentialRepository credentials, SecretCipher cipher) {
        this.credentials = credentials;
        this.cipher = cipher;
    }

    public GitAuth forProject(Project project) {
        if (project.getGitCredentialId() == null) {
            return GitAuth.none();
        }
        return credentials.findById(project.getGitCredentialId())
            .map(credential -> new GitAuth(credential.getType(), credential.getUsername(),
                cipher.decrypt(credential.getSecretEnc())))
            .orElse(GitAuth.none());
    }
}
```

`CloneStage.java`：

```java
package com.local.cicd.pipeline.stage;

import com.local.cicd.build.GitAuthProvider;
import com.local.cicd.build.StageType;
import com.local.cicd.common.PathGuard;
import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigOutput;
import com.local.cicd.config.ConfigOutputService;
import com.local.cicd.config.RendererRegistry;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandRunner;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.git.CloneResult;
import com.local.cicd.git.GitService;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.Stage;
import com.local.cicd.pipeline.StageException;
import com.local.cicd.pipeline.StageResult;
import com.local.cicd.variable.RenderedVariable;
import com.local.cicd.variable.VariableService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class CloneStage implements Stage {

    private final GitService gitService;
    private final GitAuthProvider gitAuthProvider;
    private final CommandRunner commandRunner;
    private final CommandResolver commandResolver;
    private final ConfigOutputService configOutputService;
    private final VariableService variableService;
    private final RendererRegistry rendererRegistry;

    public CloneStage(GitService gitService,
                      GitAuthProvider gitAuthProvider,
                      CommandRunner commandRunner,
                      CommandResolver commandResolver,
                      ConfigOutputService configOutputService,
                      VariableService variableService,
                      RendererRegistry rendererRegistry) {
        this.gitService = gitService;
        this.gitAuthProvider = gitAuthProvider;
        this.commandRunner = commandRunner;
        this.commandResolver = commandResolver;
        this.configOutputService = configOutputService;
        this.variableService = variableService;
        this.rendererRegistry = rendererRegistry;
    }

    @Override
    public StageType type() {
        return StageType.CLONE;
    }

    @Override
    public StageResult run(BuildContext ctx) {
        probeGit(ctx);

        String ref = resolveRef(ctx);
        CloneResult clone = gitService.prepareWorkspace(
            ctx.getBuildNo(),
            ctx.getSettings().slug(),
            ctx.getProject().getRepoUrl(),
            ref,
            ctx.getSettings().modulePath(),
            gitAuthProvider.forProject(ctx.getProject()));

        ctx.setWorkspace(clone.workspace());
        ctx.setPomVersion(clone.pomVersion());
        ctx.setCommitSha(clone.commitSha());
        ctx.setCommitSubject(clone.commitSubject());

        ctx.getLog().line("工作区: " + clone.workspace());
        ctx.getLog().line("pom 版本: " + clone.pomVersion());
        ctx.getLog().line("commit: " + clone.commitSha() + " " + clone.commitSubject());

        renderBuildOutputs(ctx);

        return StageResult.ok("commit " + clone.commitSha() + "，版本 " + clone.pomVersion());
    }

    private void probeGit(BuildContext ctx) {
        CommandResult probe = commandRunner.run(
            CommandSpec.of(Path.of("."), commandResolver.git(), "--version")
                .withTimeout(Duration.ofSeconds(30)),
            line -> ctx.getLog().line(line));
        if (!probe.success()) {
            throw new StageException("git 不可用（请在 cicd.tools.git 指定路径）: " + probe.output());
        }
        ctx.getLog().line("git: " + probe.output().trim());
    }

    private static String resolveRef(BuildContext ctx) {
        if (ctx.getTriggerCommit() != null && !ctx.getTriggerCommit().isBlank()) {
            return ctx.getTriggerCommit().trim();
        }
        if (ctx.getTriggerBranch() != null && !ctx.getTriggerBranch().isBlank()) {
            return ctx.getTriggerBranch().trim();
        }
        return ctx.getSettings().branch();
    }

    private void renderBuildOutputs(BuildContext ctx) {
        List<ConfigOutput> outputs = configOutputService.enabledFor(
            ctx.getProject().getId(), ConfigAnchor.BUILD);
        if (outputs.isEmpty()) {
            return;
        }
        List<RenderedVariable> variables = variableService.loadForRender(ctx.getProject().getId());

        for (ConfigOutput output : outputs) {
            Path target = PathGuard.resolveInside(ctx.getWorkspace(), output.getTargetPath());
            try {
                if (target.getParent() != null) {
                    Files.createDirectories(target.getParent());
                }
                String content = rendererRegistry.rendererFor(output.getFormat())
                    .render(output.getTemplate(), variables);
                Files.writeString(target, content, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new StageException("写入 BUILD 配置失败: " + output.getTargetPath(), e);
            }
            ctx.getLog().line("写入 BUILD 配置: " + output.getTargetPath());
        }
    }
}
```

- [ ] **Step 7: 写 `JarResolver` 与 `MavenBuildStage`**

`JarResolver.java`：

```java
package com.local.cicd.pipeline.stage;

import com.local.cicd.pipeline.StageException;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

@Component
public class JarResolver {

    private static final List<String> EXCLUDED_SUFFIXES =
        List.of("-sources.jar", "-javadoc.jar", ".original");
    private static final int MAX_DEPTH = 6;

    public String resolve(Path workspace, String modulePath, String glob) {
        Path base = modulePath == null || modulePath.isBlank()
            ? workspace
            : workspace.resolve(modulePath).normalize();
        if (!Files.isDirectory(base)) {
            throw new StageException("模块目录不存在: " + base);
        }
        PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + glob);
        List<String> matches = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(base, MAX_DEPTH)) {
            stream.filter(Files::isRegularFile)
                .filter(path -> !excluded(path))
                .filter(path -> matcher.matches(base.relativize(path)))
                .forEach(path -> matches.add(toUnixPath(workspace.relativize(path))));
        } catch (IOException e) {
            throw new StageException("扫描构建产物失败: " + base, e);
        }

        if (matches.isEmpty()) {
            throw new StageException("构建未产出 jar：在 " + base + " 未匹配到 " + glob);
        }
        if (matches.size() > 1) {
            throw new StageException("匹配到多个 jar，无法确定产物："
                + System.lineSeparator() + "- " + String.join(System.lineSeparator() + "- ", matches)
                + System.lineSeparator() + "请配置 jar_glob 或 module_path");
        }
        return matches.get(0);
    }

    private static boolean excluded(Path path) {
        String name = path.getFileName().toString();
        return EXCLUDED_SUFFIXES.stream().anyMatch(name::endsWith);
    }

    private static String toUnixPath(Path path) {
        return path.toString().replace('\\', '/');
    }
}
```

`MavenBuildStage.java`：

```java
package com.local.cicd.pipeline.stage;

import com.local.cicd.build.BuildCancelRegistry;
import com.local.cicd.build.StageType;
import com.local.cicd.exec.CommandLineTokenizer;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandRunner;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.exec.ShellCommand;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.Stage;
import com.local.cicd.pipeline.StageException;
import com.local.cicd.pipeline.StageResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class MavenBuildStage implements Stage {

    static final Duration BUILD_TIMEOUT = Duration.ofMinutes(30);

    private final CommandRunner commandRunner;
    private final CommandResolver commandResolver;
    private final JarResolver jarResolver;

    public MavenBuildStage(CommandRunner commandRunner,
                           CommandResolver commandResolver,
                           JarResolver jarResolver) {
        this.commandRunner = commandRunner;
        this.commandResolver = commandResolver;
        this.jarResolver = jarResolver;
    }

    @Override
    public StageType type() {
        return StageType.BUILD;
    }

    @Override
    public StageResult run(BuildContext ctx) {
        CommandSpec spec = commandSpec(ctx);
        ctx.getLog().line("执行: " + String.join(" ", spec.argv()));

        CommandResult result = commandRunner.run(
            BuildCancelRegistry.runKey(ctx.getBuildId()),
            spec,
            line -> ctx.getLog().line(line));

        ctx.getAttributes().put("exitCode", String.valueOf(result.exitCode()));

        if (result.timedOut()) {
            throw new StageException("TIMEOUT after " + BUILD_TIMEOUT.toMinutes() + "m");
        }
        if (!result.success()) {
            throw new StageException("mvn 退出码 " + result.exitCode());
        }

        String jarPath = jarResolver.resolve(ctx.getWorkspace(),
            ctx.getSettings().modulePath(), ctx.getSettings().jarGlob());
        ctx.setJarPath(jarPath);
        ctx.getLog().line("构建产物: " + jarPath);
        return StageResult.ok("产物 " + jarPath);
    }

    CommandSpec commandSpec(BuildContext ctx) {
        String custom = ctx.getProject().getBuildCommand();
        if (custom != null && !custom.isBlank()) {
            return new CommandSpec(ShellCommand.argv(custom), ctx.getWorkspace(),
                Map.of("MAVEN_OPTS", "-Dfile.encoding=UTF-8"), BUILD_TIMEOUT);
        }
        List<String> tokens = CommandLineTokenizer.split(ctx.getSettings().buildCommand());
        List<String> argv = new ArrayList<>();
        argv.add(commandResolver.mvn());
        if (tokens.size() > 1) {
            argv.addAll(tokens.subList(1, tokens.size()));
        } else {
            argv.addAll(List.of("-B", "-DskipTests", "-Dfile.encoding=UTF-8", "clean", "package"));
        }
        return new CommandSpec(argv, ctx.getWorkspace(),
            Map.of("MAVEN_OPTS", "-Dfile.encoding=UTF-8"), BUILD_TIMEOUT);
    }
}
```

说明：默认命令来自 `ResolvedProjectSettings.buildCommand()`（M1 已包含 `-pl <module> -am`），只把第一个 token `mvn` 换成 `CommandResolver.mvn()`，其余原样保留为 argv，**不**经过 shell。

- [ ] **Step 8: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=CommandLineTokenizerTest,JarResolverTest,MavenBuildStageTest`

Expected: PASS（14 个用例）；不需要本机装 Maven。

Run: `cd backend && ./mvnw -q test -Dtest=ProcessCommandRunnerTest`

Expected: PASS（8 个用例，其中 `.cmd` 用例只在 Windows 跑）。

Run: `cd backend && ./mvnw -q test -Dtest=CloneStageIT`

Expected: PASS（3 个用例）。`failsFastWhenRepoIsUnreachable` 依赖 `file:///definitely-not-a-repo.git` 不存在，Linux 上同样成立。

- [ ] **Step 9: Commit**

```bash
git add backend/src/main/java/com/local/cicd/exec backend/src/main/java/com/local/cicd/pipeline/stage backend/src/main/java/com/local/cicd/build/GitAuthProvider.java backend/src/test/java/com/local/cicd/exec backend/src/test/java/com/local/cicd/pipeline/stage
git commit -m "feat: CLONE 与 BUILD 阶段（含进程取消与 jar 定位）"
```

---

### Task 10: TagStage 与 HTTP 层（建单/查询/取消/重推/SSE/日志下载）

**Files:**
- Create: `backend/src/main/java/com/local/cicd/pipeline/stage/TagStage.java`
- Create: `backend/src/main/java/com/local/cicd/build/RetagService.java`
- Create: `backend/src/main/java/com/local/cicd/build/BuildController.java`
- Create: `backend/src/main/java/com/local/cicd/build/BuildStreamController.java`
- Create: `backend/src/main/java/com/local/cicd/build/BuildStreamService.java`
- Create: `backend/src/main/java/com/local/cicd/build/dto/RetagResponse.java`
- Modify: `backend/src/main/java/com/local/cicd/git/GitService.java`（新增 `pushTagWithDetails`）
- Test: `backend/src/test/java/com/local/cicd/pipeline/stage/TagStageIT.java`
- Test: `backend/src/test/java/com/local/cicd/build/BuildControllerIT.java`
- Test: `backend/src/test/java/com/local/cicd/build/BuildStreamControllerIT.java`
- Test: `backend/src/test/java/com/local/cicd/build/RetagServiceIT.java`

**Interfaces:**
- Consumes: `GitService.createAnnotatedTag/pushTag/listTags`（M2）、`TagSequenceStore`/`TagNameGenerator`（M2）、`BuildService`（任务 6）、`CloneStage`/`GitAuthProvider`（任务 9）、`BuildLogReader`（任务 5）
- Produces:
  - `TagStage`（`StageType.TAG`：生成 tag、注解 tag、可选推送，推送失败返回 `WARNING`）
  - `GitService.pushTagWithDetails(Path, String, GitAuth) : TagOutcome`
  - `RetagService.retag(long buildId) : RetagResponse`
  - `BuildController`：`POST /api/projects/{projectId}/builds`、`GET /api/builds`、`GET /api/builds/{id}`、`GET /api/builds/{id}/stages`、`POST /api/builds/{id}/cancel`、`POST /api/builds/{id}/retag`、`GET /api/builds/{id}/log`
  - `BuildStreamController`：`GET /api/builds/{id}/stream?offset=N`
  - `BuildStreamService.open(long buildId, long offset) : SseEmitter`

- [ ] **Step 1: 给 `GitService` 加带 stderr 的推送**

`GitService` 追加（保留现有 `pushTag`）：

```java
    public TagOutcome pushTagWithDetails(Path workspace, String tag, GitAuth auth) {
        CommandResult result = runner.run(gitSpec(workspace, auth,
            "-C", workspace.toString(), "push", "origin", "refs/tags/" + tag), line -> { });
        if (result.success()) {
            return new TagOutcome(tag, PushStatus.PUSHED, null);
        }
        return new TagOutcome(tag, PushStatus.FAILED, lastLines(result.output(), 20));
    }

    private static String lastLines(String text, int count) {
        if (text == null || text.isBlank()) {
            return "";
        }
        java.util.List<String> lines = text.lines().filter(line -> !line.isBlank()).toList();
        int from = Math.max(0, lines.size() - count);
        return String.join(System.lineSeparator(), lines.subList(from, lines.size()));
    }
```

- [ ] **Step 2: 写失败测试**

`TagStageIT.java`：

```java
package com.local.cicd.pipeline.stage;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.build.Build;
import com.local.cicd.build.BuildService;
import com.local.cicd.build.EffectiveSettings;
import com.local.cicd.build.EffectiveSettingsFactory;
import com.local.cicd.build.StageStatus;
import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.git.GitAuth;
import com.local.cicd.git.GitService;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.StageResult;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.support.GitFixture;
import com.local.cicd.support.RecordingBuildLog;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class TagStageIT extends AbstractIntegrationTest {

    @Autowired
    TagStage stage;

    @Autowired
    BuildService buildService;

    @Autowired
    ProjectService projectService;

    @Autowired
    ProjectSettingsResolver settingsResolver;

    @Autowired
    EffectiveSettingsFactory effectiveFactory;

    @Autowired
    GitService gitService;

    private Project project(GitFixture fixture, boolean pushEnabled) {
        return projectService.create(new ProjectRequest("Tag Demo", fixture.remote.toString(),
            null, "main", null, null, null, pushEnabled, null, null,
            null, null, null, null, null, null, false, null));
    }

    private BuildContext context(Project project, Build build, GitFixture fixture) {
        ResolvedProjectSettings settings = settingsResolver.resolve(project, null);
        EffectiveSettings effective = effectiveFactory.create(settings);
        BuildContext ctx = new BuildContext(build.getId(), build.getBuildNo(), project, settings,
            effective, "main", null, new RecordingBuildLog());
        var clone = gitService.prepareWorkspace(build.getBuildNo(), project.getSlug(),
            project.getRepoUrl(), "main", null, GitAuth.none());
        ctx.setWorkspace(clone.workspace());
        ctx.setPomVersion(clone.pomVersion());
        return ctx;
    }

    @Test
    void incrementsSequencePerBuildAndSkipsPushWhenDisabled() throws Exception {
        try (GitFixture fixture = GitFixture.create("3.1.0")) {
            Project project = project(fixture, false);
            Build first = buildService.create(project.getId(), BuildRequest.empty());
            Build second = buildService.create(project.getId(), BuildRequest.empty());

            StageResult firstResult = stage.run(context(project, first, fixture));
            BuildContext secondCtx = context(project, second, fixture);
            StageResult secondResult = stage.run(secondCtx);

            assertThat(firstResult.status()).isEqualTo(StageStatus.SKIPPED);
            assertThat(secondResult.status()).isEqualTo(StageStatus.SKIPPED);
            assertThat(buildService.get(first.getId()).getTagName())
                .matches("v3\\.1\\.0-\\d{6}-01");
            assertThat(secondCtx.getTag()).matches("v3\\.1\\.0-\\d{6}-02");
        }
    }

    @Test
    void pushesTagWhenEnabled() throws Exception {
        try (GitFixture fixture = GitFixture.create("4.0.0")) {
            Project project = project(fixture, true);
            Build build = buildService.create(project.getId(), BuildRequest.empty());
            BuildContext ctx = context(project, build, fixture);

            StageResult result = stage.run(ctx);

            assertThat(result.status()).isEqualTo(StageStatus.SUCCESS);
            String remoteTags = new String(new ProcessBuilder("git",
                "--git-dir", fixture.remote.toString(), "tag", "-l")
                .start().getInputStream().readAllBytes());
            assertThat(remoteTags).contains(ctx.getTag());
        }
    }

    @Test
    void pushFailureBecomesWarning() throws Exception {
        try (GitFixture fixture = GitFixture.create("5.0.0")) {
            Project project = project(fixture, true);
            Build build = buildService.create(project.getId(), BuildRequest.empty());
            BuildContext ctx = context(project, build, fixture);
            new ProcessBuilder("git", "-C", ctx.getWorkspace().toString(), "remote", "set-url",
                "origin", fixture.root.resolve("missing.git").toString()).start().waitFor();

            StageResult result = stage.run(ctx);

            assertThat(result.status()).isEqualTo(StageStatus.WARNING);
            assertThat(result.message()).contains("推送失败");
            assertThat(buildService.get(build.getId()).getTagName()).isEqualTo(ctx.getTag());
        }
    }

    @Test
    void keepsLocalTagOnPushFailure() throws Exception {
        try (GitFixture fixture = GitFixture.create("5.1.0")) {
            Project project = project(fixture, true);
            Build build = buildService.create(project.getId(), BuildRequest.empty());
            BuildContext ctx = context(project, build, fixture);
            new ProcessBuilder("git", "-C", ctx.getWorkspace().toString(), "remote", "set-url",
                "origin", fixture.root.resolve("missing.git").toString()).start().waitFor();

            stage.run(ctx);

            assertThat(gitService.listTags(ctx.getWorkspace())).contains(ctx.getTag());
        }
    }
}
```

`BuildControllerIT.java`：

```java
package com.local.cicd.build;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class BuildControllerIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    BuildService buildService;

    @Autowired
    ProjectService projectService;

    private long project(String name) {
        return projectService.create(new ProjectRequest(name,
            "https://example.com/" + name + ".git", null, "main", null, null, null,
            false, null, null, null, null, null, null, null, null, false, null)).getId();
    }

    @Test
    void createsQueuedBuildWithSevenPendingStages() throws Exception {
        long projectId = project("ctrl-create");

        mvc.perform(post("/api/projects/" + projectId + "/builds")
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.buildNo").value(1))
            .andExpect(jsonPath("$.status").value("QUEUED"))
            .andExpect(jsonPath("$.projectSlug").value("ctrl-create"))
            .andExpect(jsonPath("$.stages.length()").value(7))
            .andExpect(jsonPath("$.stages[0].stage").value("CLONE"))
            .andExpect(jsonPath("$.stages[0].status").value("PENDING"));
    }

    @Test
    void acceptsEmptyBodyAndBranchOverride() throws Exception {
        long projectId = project("ctrl-body");

        mvc.perform(post("/api/projects/" + projectId + "/builds"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.branch").value("main"));

        mvc.perform(post("/api/projects/" + projectId + "/builds")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"branch":"release/2.0","tagPush":false}
                    """))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.branch").value("release/2.0"))
            .andExpect(jsonPath("$.buildNo").value(2));
    }

    @Test
    void rejectsConcurrentBuildOnSameProject() throws Exception {
        long projectId = project("ctrl-busy");
        Build build = buildService.create(projectId, com.local.cicd.build.dto.BuildRequest.empty());
        buildService.startRunning(build.getId());

        mvc.perform(post("/api/projects/" + projectId + "/builds")
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("BUILD_ALREADY_RUNNING"));
    }

    @Test
    void pagesAndFiltersBuilds() throws Exception {
        long projectId = project("ctrl-page");
        Build first = buildService.create(projectId,
            com.local.cicd.build.dto.BuildRequest.empty());
        buildService.create(projectId, com.local.cicd.build.dto.BuildRequest.empty());
        buildService.startRunning(first.getId());
        buildService.completeBuild(first.getId(), BuildStatus.SUCCESS, null, null);

        mvc.perform(get("/api/builds").param("projectId", String.valueOf(projectId))
                .param("status", "SUCCESS").param("page", "0").param("size", "10"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.content[0].buildNo").value(1))
            .andExpect(jsonPath("$.content[0].stages.length()").value(0));
    }

    @Test
    void returnsDetailWithStages() throws Exception {
        long projectId = project("ctrl-detail");
        Build build = buildService.create(projectId,
            com.local.cicd.build.dto.BuildRequest.empty());

        mvc.perform(get("/api/builds/" + build.getId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(build.getId()))
            .andExpect(jsonPath("$.stages.length()").value(7));

        mvc.perform(get("/api/builds/" + build.getId() + "/stages"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(7));
    }

    @Test
    void cancelsQueuedBuild() throws Exception {
        long projectId = project("ctrl-cancel");
        Build build = buildService.create(projectId,
            com.local.cicd.build.dto.BuildRequest.empty());

        mvc.perform(post("/api/builds/" + build.getId() + "/cancel"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void rejectsCancelOfTerminalBuild() throws Exception {
        long projectId = project("ctrl-cancel-done");
        Build build = buildService.create(projectId,
            com.local.cicd.build.dto.BuildRequest.empty());
        buildService.startRunning(build.getId());
        buildService.completeBuild(build.getId(), BuildStatus.SUCCESS, null, null);

        mvc.perform(post("/api/builds/" + build.getId() + "/cancel"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("BUILD_NOT_CANCELLABLE"));
    }

    @Test
    void downloadsLogFile() throws Exception {
        long projectId = project("ctrl-log");
        Build build = buildService.create(projectId,
            com.local.cicd.build.dto.BuildRequest.empty());
        Path logFile = Path.of(System.getProperty("java.io.tmpdir"), "cicd-test", "logs",
            "ctrl-log", build.getBuildNo() + ".log");
        Files.createDirectories(logFile.getParent());
        Files.writeString(logFile, "[CLONE] == SUCCESS pw=********\n");
        buildService.attachLog(build.getId(), logFile);

        mvc.perform(get("/api/builds/" + build.getId() + "/log"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
            .andExpect(content().string(containsString("[CLONE] == SUCCESS")));
    }

    @Test
    void returns404WhenLogMissing() throws Exception {
        long projectId = project("ctrl-log-missing");
        Build build = buildService.create(projectId,
            com.local.cicd.build.dto.BuildRequest.empty());

        mvc.perform(get("/api/builds/" + build.getId() + "/log"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("BUILD_LOG_NOT_FOUND"));
    }
}
```

`BuildStreamControllerIT.java`：

```java
package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractWebIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class BuildStreamControllerIT extends AbstractWebIntegrationTest {

    @Autowired
    BuildService buildService;

    @Autowired
    ProjectService projectService;

    @Test
    void replaysLogFromOffsetAndClosesWithStatus() throws Exception {
        long projectId = projectService.create(new ProjectRequest("Stream Demo",
            "https://example.com/stream.git", null, "main", null, null, null,
            false, null, null, null, null, null, null, null, null, false, null)).getId();
        Build build = buildService.create(projectId, BuildRequest.empty());

        Path logFile = Path.of(System.getProperty("java.io.tmpdir"), "cicd-test", "logs",
            "stream-demo", build.getBuildNo() + ".log");
        Files.createDirectories(logFile.getParent());
        Files.writeString(logFile, "[CLONE] line-one\n[CLONE] line-two\n");
        buildService.attachLog(build.getId(), logFile);
        buildService.startRunning(build.getId());
        buildService.completeBuild(build.getId(), BuildStatus.SUCCESS, null, null);

        String body = readStream(build.getId(), 0);

        assertThat(body).contains("event:log");
        assertThat(body).contains("line-one");
        assertThat(body).contains("line-two");
        assertThat(body).contains("event:stage");
        assertThat(body).contains("event:status");
        assertThat(body).contains("SUCCESS");
    }

    @Test
    void honoursOffsetForIncrementalReplay() throws Exception {
        long projectId = projectService.create(new ProjectRequest("Stream Offset",
            "https://example.com/stream-offset.git", null, "main", null, null, null,
            false, null, null, null, null, null, null, null, null, false, null)).getId();
        Build build = buildService.create(projectId, BuildRequest.empty());

        Path logFile = Path.of(System.getProperty("java.io.tmpdir"), "cicd-test", "logs",
            "stream-offset", build.getBuildNo() + ".log");
        Files.createDirectories(logFile.getParent());
        String head = "[CLONE] skipped-line\n";
        Files.writeString(logFile, head + "[CLONE] fresh-line\n");
        buildService.attachLog(build.getId(), logFile);
        buildService.startRunning(build.getId());
        buildService.completeBuild(build.getId(), BuildStatus.SUCCESS, null, null);

        String body = readStream(build.getId(), head.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);

        assertThat(body).contains("fresh-line");
        assertThat(body).doesNotContain("skipped-line");
    }

    private String readStream(long buildId, long offset) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create(baseUrl() + "/api/builds/" + buildId + "/stream?offset=" + offset))
            .timeout(Duration.ofSeconds(20))
            .GET()
            .build();
        HttpResponse<Stream<String>> response = HttpClient.newHttpClient()
            .send(request, HttpResponse.BodyHandlers.ofLines());
        try (Stream<String> lines = response.body()) {
            return lines.collect(Collectors.joining("\n"));
        }
    }
}
```

`RetagServiceIT.java`：

```java
package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.git.GitAuth;
import com.local.cicd.git.GitService;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.support.GitFixture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RetagServiceIT extends AbstractIntegrationTest {

    @Autowired
    RetagService retagService;

    @Autowired
    BuildService buildService;

    @Autowired
    ProjectService projectService;

    @Autowired
    GitService gitService;

    @Test
    void recreatesAndPushesRecordedTag() throws Exception {
        try (GitFixture fixture = GitFixture.create("6.0.0")) {
            Project project = projectService.create(new ProjectRequest("Retag Demo",
                fixture.remote.toString(), null, "main", null, null, null,
                false, null, null, null, null, null, null, null, null, false, null));
            Build build = buildService.create(project.getId(), BuildRequest.empty());

            var clone = gitService.prepareWorkspace(build.getBuildNo(), project.getSlug(),
                project.getRepoUrl(), "main", null, GitAuth.none());
            String tag = "v6.0.0-261201-01";
            gitService.createAnnotatedTag(clone.workspace(), tag, "build #1");
            buildService.reserveTag(build.getId(), tag);
            buildService.startRunning(build.getId());
            buildService.completeBuild(build.getId(), BuildStatus.SUCCESS, null, null);

            new ProcessBuilder("git", "-C", clone.workspace().toString(), "tag", "-d", tag)
                .start().waitFor();

            var result = retagService.retag(build.getId());

            assertThat(result.tag()).isEqualTo(tag);
            assertThat(result.status()).isEqualTo("PUSHED");
            String remoteTags = new String(new ProcessBuilder("git",
                "--git-dir", fixture.remote.toString(), "tag", "-l")
                .start().getInputStream().readAllBytes());
            assertThat(remoteTags).contains(tag);
        }
    }

    @Test
    void rejectsBuildWithoutTag() {
        Project project = projectService.create(new ProjectRequest("Retag Empty",
            "https://example.com/retag-empty.git", null, "main", null, null, null,
            false, null, null, null, null, null, null, null, null, false, null));
        Build build = buildService.create(project.getId(), BuildRequest.empty());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> retagService.retag(build.getId()))
            .isInstanceOf(com.local.cicd.common.ApiException.class)
            .hasMessageContaining("尚未生成 tag");
    }
}
```

- [ ] **Step 3: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=TagStageIT,BuildControllerIT,BuildStreamControllerIT,RetagServiceIT`

Expected: 编译失败。

- [ ] **Step 4: 写 `TagStage`**

```java
package com.local.cicd.pipeline.stage;

import com.local.cicd.build.BuildService;
import com.local.cicd.build.GitAuthProvider;
import com.local.cicd.build.StageType;
import com.local.cicd.git.GitService;
import com.local.cicd.git.PushStatus;
import com.local.cicd.git.TagNameGenerator;
import com.local.cicd.git.TagOutcome;
import com.local.cicd.git.TagSequenceStore;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.Stage;
import com.local.cicd.pipeline.StageException;
import com.local.cicd.pipeline.StageResult;
import java.time.LocalDate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

@Component
public class TagStage implements Stage {

    private static final int RESERVE_ATTEMPTS = 2;

    private final BuildService buildService;
    private final GitService gitService;
    private final GitAuthProvider gitAuthProvider;
    private final TagSequenceStore sequenceStore;

    public TagStage(BuildService buildService, GitService gitService,
                    GitAuthProvider gitAuthProvider, TagSequenceStore sequenceStore) {
        this.buildService = buildService;
        this.gitService = gitService;
        this.gitAuthProvider = gitAuthProvider;
        this.sequenceStore = sequenceStore;
    }

    @Override
    public StageType type() {
        return StageType.TAG;
    }

    @Override
    public StageResult run(BuildContext ctx) {
        String pomVersion = ctx.getPomVersion();
        if (pomVersion == null || pomVersion.isBlank()) {
            throw new StageException("缺少 pom 版本，无法生成 tag（请检查 CLONE 阶段）");
        }

        LocalDate today = ctx.getEffective().today();
        String day = ctx.getEffective().day();
        String tag = reserveTagName(ctx, pomVersion, today, day);
        ctx.setTag(tag);

        gitService.createAnnotatedTag(ctx.getWorkspace(), tag,
            "build #" + ctx.getBuildNo());
        ctx.getLog().line("已创建本地 tag: " + tag);

        if (!ctx.getEffective().tagPushEnabled()) {
            return StageResult.skipped("tag 推送已关闭（tag " + tag + " 仅本地）");
        }

        TagOutcome outcome = gitService.pushTagWithDetails(ctx.getWorkspace(), tag,
            gitAuthProvider.forProject(ctx.getProject()));
        if (outcome.status() == PushStatus.PUSHED) {
            return StageResult.ok("tag " + tag + " 已推送");
        }
        return StageResult.warning("tag 推送失败（本地 tag 已创建）: " + outcome.message());
    }

    private String reserveTagName(BuildContext ctx, String pomVersion, LocalDate today, String day) {
        for (int attempt = 0; attempt < RESERVE_ATTEMPTS; attempt++) {
            int seq = sequenceStore.nextSeq(ctx.getProject().getId(), pomVersion, day);
            String candidate = TagNameGenerator.tag(pomVersion, today, seq);
            try {
                buildService.reserveTag(ctx.getBuildId(), candidate);
                return candidate;
            } catch (DataIntegrityViolationException e) {
                ctx.getLog().line("tag 名冲突，重试: " + candidate);
            }
        }
        throw new StageException("tag 名称连续冲突两次，放弃生成");
    }
}
```

- [ ] **Step 5: 写 `RetagService` 与 `RetagResponse`**

`dto/RetagResponse.java`：

```java
package com.local.cicd.build.dto;

public record RetagResponse(String tag, String status, String message) {
}
```

`RetagService.java`：

```java
package com.local.cicd.build;

import com.local.cicd.build.dto.RetagResponse;
import com.local.cicd.common.ApiException;
import com.local.cicd.git.CloneResult;
import com.local.cicd.git.GitAuth;
import com.local.cicd.git.GitService;
import com.local.cicd.git.TagOutcome;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import org.springframework.stereotype.Service;

@Service
public class RetagService {

    private final BuildService buildService;
    private final ProjectService projectService;
    private final ProjectSettingsResolver settingsResolver;
    private final GitService gitService;
    private final GitAuthProvider gitAuthProvider;

    public RetagService(BuildService buildService, ProjectService projectService,
                        ProjectSettingsResolver settingsResolver, GitService gitService,
                        GitAuthProvider gitAuthProvider) {
        this.buildService = buildService;
        this.projectService = projectService;
        this.settingsResolver = settingsResolver;
        this.gitService = gitService;
        this.gitAuthProvider = gitAuthProvider;
    }

    public RetagResponse retag(long buildId) {
        Build build = buildService.get(buildId);
        if (build.getTagName() == null || build.getTagName().isBlank()) {
            throw ApiException.conflict("BUILD_NOT_TAGGED", "构建尚未生成 tag: " + buildId);
        }
        Project project = projectService.get(build.getProjectId());
        ResolvedProjectSettings settings = settingsResolver.resolve(project, null);
        GitAuth auth = gitAuthProvider.forProject(project);

        CloneResult clone = gitService.prepareWorkspace(build.getBuildNo(), project.getSlug(),
            project.getRepoUrl(), build.getCommitSha(), settings.modulePath(), auth);

        if (!gitService.listTags(clone.workspace()).contains(build.getTagName())) {
            gitService.createAnnotatedTag(clone.workspace(), build.getTagName(),
                "build #" + build.getBuildNo());
        }

        TagOutcome outcome = gitService.pushTagWithDetails(clone.workspace(),
            build.getTagName(), auth);
        return new RetagResponse(build.getTagName(), outcome.status().name(), outcome.message());
    }
}
```

- [ ] **Step 6: 写 SSE 服务**

`BuildStreamService.java`：

```java
package com.local.cicd.build;

import com.local.cicd.build.dto.StageResponse;
import com.local.cicd.build.log.BuildLogReader;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class BuildStreamService {

    private static final Logger log = LoggerFactory.getLogger(BuildStreamService.class);
    private static final long POLL_INTERVAL_MS = 800;
    private static final long KEEPALIVE_INTERVAL_MS = 15_000;

    private final BuildService buildService;
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "cicd-sse");
        thread.setDaemon(true);
        return thread;
    });

    public BuildStreamService(BuildService buildService) {
        this.buildService = buildService;
    }

    public SseEmitter open(long buildId, long offset) {
        buildService.get(buildId);

        SseEmitter emitter = new SseEmitter(0L);
        Session session = new Session(buildId, offset);
        ScheduledFuture<?> future = scheduler.scheduleWithFixedDelay(
            () -> tick(emitter, session), 0, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);

        Runnable stop = () -> {
            session.closed = true;
            future.cancel(false);
        };
        emitter.onCompletion(stop);
        emitter.onTimeout(stop);
        emitter.onError(error -> stop.run());
        return emitter;
    }

    private void tick(SseEmitter emitter, Session session) {
        if (session.closed) {
            return;
        }
        try {
            Build build = buildService.get(session.buildId);

            if (build.getLogPath() != null) {
                BuildLogReader.Tail tail = BuildLogReader.read(Path.of(build.getLogPath()),
                    session.offset);
                if (!tail.lines().isEmpty()) {
                    session.offset = tail.offset();
                    emitter.send(SseEmitter.event().name("log")
                        .data(new LogEvent(tail.offset(), tail.lines())));
                    session.lastWrite = System.currentTimeMillis();
                }
            }

            List<StageResponse> stages = buildService.stageResponses(session.buildId);
            Set<String> current = new HashSet<>();
            for (StageResponse stage : stages) {
                String signature = stage.stage() + ":" + stage.status() + ":"
                    + (stage.message() == null ? "" : stage.message());
                current.add(signature);
                if (!session.emitted.contains(signature)) {
                    emitter.send(SseEmitter.event().name("stage")
                        .data(new StageEvent(stage.stage().name(), stage.status().name(),
                            stage.message())));
                }
            }
            session.emitted = current;

            if (build.getStatus().terminal()) {
                emitter.send(SseEmitter.event().name("status")
                    .data(new StatusEvent(build.getStatus().name())));
                session.closed = true;
                emitter.complete();
                return;
            }

            long now = System.currentTimeMillis();
            if (now - session.lastWrite >= KEEPALIVE_INTERVAL_MS) {
                emitter.send(SseEmitter.event().comment("keep-alive"));
                session.lastWrite = now;
            }
        } catch (Exception e) {
            session.closed = true;
            log.debug("SSE 连接结束: build={}", session.buildId, e);
            try {
                emitter.completeWithError(e);
            } catch (Exception ignored) {
                // 连接已经关闭
            }
        }
    }

    public record LogEvent(long offset, List<String> lines) {
    }

    public record StageEvent(String stage, String status, String message) {
    }

    public record StatusEvent(String status) {
    }

    private static final class Session {

        private final long buildId;
        private long offset;
        private volatile boolean closed;
        private long lastWrite = System.currentTimeMillis();
        private Set<String> emitted = Set.of();

        private Session(long buildId, long offset) {
            this.buildId = buildId;
            this.offset = Math.max(0, offset);
        }
    }
}
```

- [ ] **Step 7: 写两个控制器**

`BuildController.java`：

```java
package com.local.cicd.build;

import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.build.dto.BuildResponse;
import com.local.cicd.build.dto.RetagResponse;
import com.local.cicd.build.dto.StageResponse;
import com.local.cicd.common.ApiException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class BuildController {

    private final BuildService buildService;
    private final BuildDispatcher dispatcher;
    private final RetagService retagService;

    public BuildController(BuildService buildService, BuildDispatcher dispatcher,
                           RetagService retagService) {
        this.buildService = buildService;
        this.dispatcher = dispatcher;
        this.retagService = retagService;
    }

    @PostMapping("/projects/{projectId}/builds")
    public ResponseEntity<BuildResponse> create(@PathVariable long projectId,
                                                @RequestBody(required = false) BuildRequest request) {
        BuildRequest body = request == null ? BuildRequest.empty() : request;
        Build build = buildService.create(projectId, body);
        dispatcher.enqueue(build.getId());
        return ResponseEntity.accepted().body(buildService.response(build.getId()));
    }

    /** 返回 Spring Data Page；列表不带 stages（详情接口才带），按 id 倒序。 */
    @GetMapping("/builds")
    public Page<BuildResponse> list(@RequestParam(required = false) Long projectId,
                                    @RequestParam(required = false) BuildStatus status,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "20") int size) {
        return buildService.pageResponses(projectId, status,
            PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id")));
    }

    @GetMapping("/builds/{id}")
    public BuildResponse get(@PathVariable long id) {
        return buildService.response(id);
    }

    @GetMapping("/builds/{id}/stages")
    public List<StageResponse> stages(@PathVariable long id) {
        buildService.get(id);
        return buildService.stageResponses(id);
    }

    @PostMapping("/builds/{id}/cancel")
    public ResponseEntity<BuildResponse> cancel(@PathVariable long id) {
        buildService.cancel(id);
        return ResponseEntity.accepted().body(buildService.response(id));
    }

    @PostMapping("/builds/{id}/retag")
    public RetagResponse retag(@PathVariable long id) {
        return retagService.retag(id);
    }

    @GetMapping("/builds/{id}/log")
    public ResponseEntity<Resource> log(@PathVariable long id) {
        Build build = buildService.get(id);
        if (build.getLogPath() == null) {
            throw ApiException.notFound("BUILD_LOG_NOT_FOUND", "构建尚未产生日志: " + id);
        }
        Path file = Path.of(build.getLogPath());
        if (!Files.isRegularFile(file)) {
            throw ApiException.notFound("BUILD_LOG_NOT_FOUND", "日志文件不存在: " + build.getLogPath());
        }
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_TYPE, "text/plain; charset=UTF-8")
            .header(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"" + build.getBuildNo() + ".log\"")
            .body(new FileSystemResource(file));
    }
}
```

`BuildStreamController.java`：

```java
package com.local.cicd.build;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/builds")
public class BuildStreamController {

    private final BuildStreamService streamService;

    public BuildStreamController(BuildStreamService streamService) {
        this.streamService = streamService;
    }

    @GetMapping(value = "/{id}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable long id,
                             @RequestParam(defaultValue = "0") long offset) {
        return streamService.open(id, offset);
    }
}
```

- [ ] **Step 8: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=TagStageIT`

Expected: PASS（4 个用例）。

Run: `cd backend && ./mvnw -q test -Dtest=BuildControllerIT`

Expected: PASS（9 个用例）。

Run: `cd backend && ./mvnw -q test -Dtest=BuildStreamControllerIT`

Expected: PASS（2 个用例）。SSE 帧由 Spring 写成 `event:log` / `event:stage` / `event:status`（冒号后无空格），断言按此写。

Run: `cd backend && ./mvnw -q test -Dtest=RetagServiceIT`

Expected: PASS（2 个用例）。

- [ ] **Step 9: 全量回归**

Run: `cd backend && ./mvnw -q test`

Expected: 全部 PASS。若有失败，先看是不是 Spring 上下文数量增加导致同一个 DB 被并发 Flyway：测试类是串行执行的，正常情况下不会；如遇到，把该测试类的 `@SpringBootTest(properties=...)` 收敛成与其他类一致。

- [ ] **Step 10: Commit**

```bash
git add backend/src/main/java/com/local/cicd/pipeline/stage/TagStage.java backend/src/main/java/com/local/cicd/build backend/src/main/java/com/local/cicd/git/GitService.java backend/src/test/java/com/local/cicd/pipeline/stage/TagStageIT.java backend/src/test/java/com/local/cicd/build
git commit -m "feat: TAG 阶段与构建 HTTP/SSE 接口"
```

---

## 验收清单

- [ ] `cd backend && ./mvnw test` 全绿；测试不依赖 Docker（未设 `CICD_TEST_MYSQL_*` 时才用 Testcontainers）
- [ ] 建单：`POST /api/projects/{id}/builds` 返回 202，`buildNo` 项目内从 1 递增，响应里 7 条阶段全 `PENDING`
- [ ] 同项目已有 `RUNNING` 时再建单返回 409 `BUILD_ALREADY_RUNNING`
- [ ] 排队中的构建可取消：返回 202，`status=CANCELLED`，7 条阶段全部 `SKIPPED`
- [ ] 执行中的构建取消：当前阶段 `CANCELLED`，构建 `CANCELLED`，剩余阶段 `SKIPPED`，且进程确实被终止（`ProcessCommandRunnerTest.cancelKillsRunningProcessByRunKey`）
- [ ] CLONE 成功后 `build` 行里有 `pomVersion`/`commitSha`/`commitMessage`，工作区在 `{CICD_HOME}/workspaces/{slug}/{buildNo}`
- [ ] `anchor=BUILD` 的配置输出被写入工作区（内容含变量真实值，而不是星号）
- [ ] BUILD 阶段：默认命令走 argv、`-pl/-am` 生效；自定义命令走平台 shell；超时记为 `TIMEOUT after 30m`
- [ ] jar 定位：0 个 → 失败并提示未匹配；多个 → 失败并列出全部候选；`*-sources.jar`/`*-javadoc.jar`/`*.original` 被排除
- [ ] TAG 阶段：tag 形如 `v{pomVersion}-{YYMMDD}-{NN}`，序号按「项目+版本+当天」递增；推送失败是 `WARNING`，构建继续
- [ ] 构建失败时 `error_stage` 精确指向失败阶段，后续阶段 `SKIPPED`，`build_stage.exit_code` 有值
- [ ] 应用重启恢复：`RUNNING` → `INTERRUPTED` 且 `error_stage` 是中断时所在阶段；`QUEUED` 会重新入队
- [ ] 并发：全局 RUNNING 数不超过 `CICD_MAX_CONCURRENT_BUILDS`；同一项目同时只有一个 RUNNING（`BuildDispatcherIT`）
- [ ] `GET /api/builds?projectId&status&page&size` 分页可用，`content[]` 含 `buildNo/projectSlug/status`，`stages` 为空数组
- [ ] `GET /api/builds/{id}` 返回完整 21 个字段 + 7 条阶段
- [ ] `GET /api/builds/{id}/stream?offset=N` 只补发 offset 之后的完整行，尾随的半行等到下次；15 秒没有新输出时出现 `: keep-alive` 注释帧；终态发 `event:status` 后连接关闭
- [ ] `GET /api/builds/{id}/log` 下载的是脱敏后的原始文件，`text/plain; charset=UTF-8`
- [ ] `POST /api/builds/{id}/retag` 对已打 tag 的构建重推成功返回 `{tag,status:"PUSHED"}`；未打 tag 返回 409 `BUILD_NOT_TAGGED`
- [ ] 日志文件里不存在任何敏感明文；`SecretMaskerFactoryIT` 覆盖变量、registry 密码、git secret 三类来源
- [ ] 代码里不再出现硬编码 `Asia/Shanghai`（`grep -rn "Asia/Shanghai" backend/src/main/java` 只允许出现在 `CicdProperties` 的默认值常量与 `application.yml`）

## 本阶段的范围裁剪

1. **IMAGE/PUSH/PREPARE/DEPLOY 四阶段未实现**。测试 profile 设置 `cicd.pipeline.allow-missing-stages=true` 时，`StageRegistry` 查不到的阶段记 `SKIPPED`、消息「阶段未在本里程碑实现」，构建仍可 `SUCCESS`；**生产默认 false，同样情况直接 `FAILED`**，防止漏注册 Bean 却静默成功。M4/M5 只需新增 `Stage` 实现，`PipelineRunner` 与调度不需要改。
2. **SSH 凭据未落地**。`GitAuthProvider` 只对 `HTTPS_TOKEN` 有效（M2 的 `GitService.authArgs` 亦然），`SSH_KEY` 等同于无凭据。临时 key 文件、600 权限、用完清理属于凭据生命周期，留给 M6 与凭据轮换一起做；在此之前文档里继续标注「推荐使用 HTTPS token + 受控网络」。
3. **`tagPush` 请求级覆盖只在内存里**。`BuildRunOptions` 是 `ConcurrentHashMap`，进程重启后回落到项目设置。要持久化就得给 `build` 加列，设计稿 4.2 没有这一列，M3 不擅自加。
4. **`GET /api/builds` 列表不带阶段明细**（`stages: []`）。逐条查 7 行会造成 N+1，M7 前端只需要列表页显示 `currentStage` 与状态，详情页再拉 `/api/builds/{id}`。
5. **不做磁盘空间预检**。设计稿 11 的「`CICD_HOME` 可用空间 < 2GB 拒绝入队」与保留策略清理一起放在 M6（清理策略同批实现，避免两次遍历磁盘）。
6. **不做前置探活接口**。`PREFLIGHT_FAILED` 错误码保留给 M6 的 webhook 预检；M3 的探活发生在 CLONE（`git --version`）与 M4 的 IMAGE（`docker version`），失败直接归因到阶段。
7. **`ReleaseTagWorkflow` 保留**。它是 M2 的验收夹具，M3 的生产路径已经走 `PipelineRunner`；M7 收尾时连同它的 IT 一起删除，避免两套打 tag 逻辑长期并存。
8. **SSE 每次连接每 800ms 查一次库**（构建状态 + 7 条阶段）。MVP 量级下可接受；M6 如果出现连接数问题，把阶段变化改成事件广播，文件 tail 保持轮询。
