# M5 部署阶段 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把「配置生成」真正接到部署目录：compose 解析与 `{{key}}` 渲染、`DEPLOY` 锚点配置落盘、`.env` 生成与合并、`docker compose config -q` 校验、`docker compose up -d` 启动、部署记录留档，以及用历史镜像重部署。全部测试用 stub `docker`，不需要 Docker daemon。

**Architecture:** 新增 `deploy` 包，只做「部署目录读写 + compose 命令编排」，不解析 compose 语义、不生成 compose 内容。编排侧只加 `PrepareStage`（`StageType.PREPARE`）与 `DeployStage`（`StageType.DEPLOY`）两个薄壳（放在 `deploy` 包里，避免 M3 的 `pipeline` 包被 M5 反向塞东西）。部署目录 `{CICD_HOME}/deploy/{slug}/` 是唯一真相：工作区可以删，部署目录不能删，所以 compose / 配置文件 / `.env` 全部**复制内容**进去，不保留任何工作区引用。

**Tech Stack:** 承接 M1（Spring Boot 3.3.x、JPA、Flyway、MySQL、JUnit 5、AssertJ、MockMvc）、M2（`CommandRunner`、`CommandResolver`、`ToolProperties`）、M3（`Stage`、`BuildContext`、`StageResult`、`BuildLog`、`build`/`deploy_record` 表）、M4（docker 命令习惯）。本阶段新增无外部依赖，JSON 解析用 Spring Boot 自带的 Jackson。

## Global Constraints

承接 M1 / M2 / M3 / M4 全部约束，并新增：

- **本机没有 Docker**：任何测试都**不得真实调用** `docker`。所有 docker 交互只经 `CommandRunner` + `CommandResolver.docker()`；测试在临时目录里生成假的 `docker.cmd`（Windows）/ `docker.sh`（POSIX），把 `cicd.tools.docker` 指过去。这是 M4 建立的做法，本计划固化成 `support/DockerStub.java`
- 路径只用 `java.nio.file.Path`（`resolve` / `normalize` / `startsWith`），**禁止**字符串拼 `/` 或 `\`；跨平台判定用 `Path` 而不是字符串前缀
- 部署目录 `{CICD_HOME}/deploy/{slug}/` 永久保留；构建工作区可删。因此 compose / 配置输出 / `.env` 一律**复制内容**进部署目录，绝不写工作区路径引用
- 部署目录里的 compose 文件名固定为 `docker-compose.yml`。理由：compose 会自动发现该名字，命令行因此保持 AGENTS.md 规定的 `docker compose -p {slug} up -d --remove-orphans`，不需要额外 `-f`；同时「人肉可接手」时第一个要找的也是这个名字
- 所有 `target_path` 必须经 `PathGuard.resolveInside`；越界抛 `ApiException.badRequest("INVALID_PATH", ...)`（复用 M1 错误码，不新增）
- 生成的文件一律 **UTF-8 + LF**：显式使用 `"\n"`，禁止 `System.lineSeparator()`，禁止依赖平台默认换行（Windows 上写出的 `.env`/yml 若带 CRLF，compose 与容器内程序都可能读出脏值）
- 敏感变量（`isSecret=true`）在**生成的文件里写真实值**；脱敏只作用于日志、SSE、预览与 `deploy_record` 快照（`Masker.MASK` = 8 个 `*`）。文件里写占位符会直接破坏配置
- **脱敏内容是"先掩码再渲染"的结果**，不是"渲染真值再字符串替换"。因此快照里 `.env` 是 `KEY="********"`、YAML 是 `key: '********'`（`*` 是 YAML 别名符号，必然加引号）；断言按这个形态写，禁止为了断言好看去改渲染器
- 阶段失败用**抛异常**表达（共享契约的 `StageResult` 只有 `ok` / `warning` / `skipped`），异常消息里带 `exit=N`；`build_stage.exit_code` 落库由 M3 执行器负责，本阶段不新增接口
- 不自动回滚、不做远程服务器部署、不做滚动升级/蓝绿/多副本编排、不生成 compose 内容
- 阶段接口的包名按 M3 假设为 `com.local.cicd.build`（`Stage`、`StageType`、`StageResult`、`BuildContext`、`BuildLog`、`StageStatus`）。若 M3 落在别的包，只改 `import`

### M5 依赖的既有结构（不改名，不重建表）

`deploy_record` 由 M3 的 `V2` 迁移建表（共享契约 §5），M5 只写入。M5 假定该表至少包含：

```
deploy_record
  id               BIGINT       PK AUTO_INCREMENT
  project_id       BIGINT       NOT NULL
  build_id         BIGINT       NOT NULL
  image_ref        VARCHAR(500) NULL
  status           VARCHAR(20)  NOT NULL   -- PREPARED|SUCCESS|WARNING|FAILED|SKIPPED
  message          VARCHAR(2000) NULL
  config_snapshot  MEDIUMTEXT   NULL
  compose_snapshot MEDIUMTEXT   NULL
  created_at       DATETIME(6)  NOT NULL
```

`build` 表 M5 只读四个列：`id`、`project_id`、`build_no`、`image_ref`（重部署要按 `build_no` 找历史工作区）。若 M3 的建表列名不同（例如 `commit_subject` 而不是 `commit_message`），改本计划的测试夹具 SQL，**不改**业务代码，也不改表。

`deploy_record.config_snapshot` 建议 `MEDIUMTEXT`（MySQL 的 `TEXT` 只有 64 KB）；无论 M3 用什么类型，M5 写入前都会截断到 60 000 字符并追加 `…(truncated)`，保证不会因为快照超长把整条部署记录写失败。

## 后续计划路线图（不在本计划内）

| 计划 | 内容 |
|---|---|
| M6 | webhook、取消、重跑、日志与工作区清理策略 |
| M7 | React 前端、Linux 部署脚本、nginx 反向代理 |

---

## 文件结构

```
backend/src/main/java/com/local/cicd/
  config/
    PlaceholderTemplate.java        {{key}} 替换（从 CustomTemplateRenderer 抽出，M1 与 M5 共用）
    CustomTemplateRenderer.java     改为委托 PlaceholderTemplate（行为不变）
  deploy/
    DeployException.java            部署阶段业务异常
    ComposeSource.java              compose 内容 + 来源描述
    ComposeResolver.java            REPO 顺序查找 / OVERRIDE 渲染
    ComposeNames.java               slug → compose 项目名
    ComposeContainer.java           compose ps 的一个容器
    ComposeService.java             config -q / up / ps（唯一 docker compose 出口）
    DeployPaths.java                CICD_HOME 下的部署目录与工作区路径
    DeployStatus.java               PREPARED / SUCCESS / WARNING / FAILED / SKIPPED
    DeployRecord.java               实体（表由 M3 建）
    DeployRecordRepository.java
    DeployRecordService.java        start / finish / list
    DeployConfigWriter.java         DEPLOY 锚点配置渲染落盘 + 脱敏快照
    EnvFileWriter.java              .env 生成与合并
    DeployDirectoryWriter.java      一次写全：compose + 配置输出 + .env
    PrepareStage.java               StageType.PREPARE
    DeployStage.java                StageType.DEPLOY
    BuildImageLookup.java           重部署用的窄接口（id/project_id/build_no/image_ref）
    JdbcBuildImageLookup.java
    RedeployService.java            历史镜像重部署
    DeployController.java           GET/POST /api/projects/{id}/deploys
    dto/DeployRecordResponse.java
    dto/RedeployRequest.java
backend/src/test/java/com/local/cicd/
  support/DockerStub.java           假 docker（记录 cwd + argv，固定退出码与 stdout）
  support/TestCicdProperties.java   测试用 CicdProperties
  support/RecordingBuildLog.java    只收集行的 BuildLog
  support/BuildFixture.java         往 build 表插一条最小记录
  config/PlaceholderTemplateTest.java
  deploy/ComposeResolverTest.java
  deploy/ComposeServiceTest.java
  deploy/DeployConfigWriterTest.java
  deploy/EnvFileWriterTest.java
  deploy/PrepareStageIT.java
  deploy/DeployStageIT.java
  deploy/DeployControllerIT.java
```

---

### Task 1: 占位符替换抽取 + compose 解析

**Files:**
- Create: `backend/src/main/java/com/local/cicd/config/PlaceholderTemplate.java`
- Modify: `backend/src/main/java/com/local/cicd/config/CustomTemplateRenderer.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/DeployException.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/ComposeSource.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/ComposeResolver.java`
- Test: `backend/src/test/java/com/local/cicd/config/PlaceholderTemplateTest.java`
- Test: `backend/src/test/java/com/local/cicd/deploy/ComposeResolverTest.java`

**Interfaces:**
- Consumes: `PathGuard`（M1）、`ConfigRenderException`（M1）、`Project` / `ComposeMode` / `RenderedVariable`（M1）
- Produces:
  - `PlaceholderTemplate.substitute(String template, Map<String,String> values) : String`（未定义 key 抛 `ConfigRenderException`）
  - `CustomTemplateRenderer.render(...)` 行为不变，改为委托 `PlaceholderTemplate`
  - `ComposeException` 不新增：统一抛 `DeployException(String message[, Throwable])`
  - `ComposeSource(String origin, String content, boolean fromOverride)`
  - `ComposeResolver.resolve(Project project, Path workspace, List<RenderedVariable> variables) : ComposeSource`
  - `ComposeResolver.DEPLOY_FILE_NAME = "docker-compose.yml"`

- [ ] **Step 1: 写失败测试**

`PlaceholderTemplateTest.java`：

```java
package com.local.cicd.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class PlaceholderTemplateTest {

    @Test
    void replacesDoubleBracePlaceholders() {
        String out = PlaceholderTemplate.substitute(
            "port: {{app.port}}\nname: {{ app.name }}",
            Map.of("app.port", "8081", "app.name", "demo"));

        assertThat(out).isEqualTo("port: 8081\nname: demo");
    }

    @Test
    void leavesComposeStyleDollarPlaceholdersUntouched() {
        String out = PlaceholderTemplate.substitute(
            "image: {{image.repo}}:${TAG}\npassword: ${DB_PASSWORD}",
            Map.of("image.repo", "team/demo"));

        assertThat(out).isEqualTo("image: team/demo:${TAG}\npassword: ${DB_PASSWORD}");
    }

    @Test
    void doesNotRescanReplacementValue() {
        String out = PlaceholderTemplate.substitute(
            "a={{x}}", Map.of("x", "{{y}}"));

        assertThat(out).isEqualTo("a={{y}}");
    }

    @Test
    void failsOnUnknownKey() {
        assertThatThrownBy(() -> PlaceholderTemplate.substitute("x={{missing.key}}", Map.of()))
            .isInstanceOf(ConfigRenderException.class)
            .hasMessageContaining("missing.key");
    }

    @Test
    void failsOnNullTemplate() {
        assertThatThrownBy(() -> PlaceholderTemplate.substitute(null, Map.of()))
            .isInstanceOf(ConfigRenderException.class);
    }
}
```

`ComposeResolverTest.java`：

```java
package com.local.cicd.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.common.ApiException;
import com.local.cicd.config.ConfigRenderException;
import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.Project;
import com.local.cicd.variable.RenderedVariable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ComposeResolverTest {

    @TempDir
    Path workspace;

    private final ComposeResolver resolver = new ComposeResolver();

    private Project repoProject() {
        Project p = new Project();
        p.setName("Demo");
        p.setSlug("demo");
        p.setRepoUrl("https://example.com/demo.git");
        p.setComposeMode(ComposeMode.REPO);
        return p;
    }

    private void write(String name, String content) throws IOException {
        Path file = workspace.resolve(name);
        Files.createDirectories(file.getParent() == null ? workspace : file.getParent());
        Files.writeString(file, content);
    }

    @Test
    void prefersDockerComposeYml() throws IOException {
        write("docker-compose.yml", "services:\n  a:\n    image: a:1\n");
        write("compose.yml", "services:\n  b:\n    image: b:1\n");

        ComposeSource source = resolver.resolve(repoProject(), workspace, List.of());

        assertThat(source.origin()).isEqualTo("docker-compose.yml");
        assertThat(source.content()).contains("image: a:1");
        assertThat(source.fromOverride()).isFalse();
    }

    @Test
    void fallsBackToComposeYml() throws IOException {
        write("compose.yml", "services:\n  b:\n    image: b:1\n");

        assertThat(resolver.resolve(repoProject(), workspace, List.of()).origin())
            .isEqualTo("compose.yml");
    }

    @Test
    void fallsBackToDockerComposeYaml() throws IOException {
        write("docker-compose.yaml", "services:\n  c:\n    image: c:1\n");

        assertThat(resolver.resolve(repoProject(), workspace, List.of()).origin())
            .isEqualTo("docker-compose.yaml");
    }

    @Test
    void explicitComposePathWins() throws IOException {
        write("deploy/compose.yml", "services:\n  d:\n    image: d:1\n");
        write("docker-compose.yml", "services:\n  a:\n    image: a:1\n");
        Project project = repoProject();
        project.setComposePath("deploy/compose.yml");

        ComposeSource source = resolver.resolve(project, workspace, List.of());

        assertThat(source.origin()).isEqualTo("deploy/compose.yml");
        assertThat(source.content()).contains("image: d:1");
    }

    @Test
    void failsWhenNoCandidateExists() {
        assertThatThrownBy(() -> resolver.resolve(repoProject(), workspace, List.of()))
            .isInstanceOf(DeployException.class)
            .hasMessageContaining("docker-compose.yml")
            .hasMessageContaining("compose.yml")
            .hasMessageContaining("docker-compose.yaml");
    }

    @Test
    void failsWhenWorkspaceMissing() {
        Project project = repoProject();
        project.setComposePath("docker-compose.yml");

        assertThatThrownBy(() -> resolver.resolve(project, null, List.of()))
            .isInstanceOf(DeployException.class)
            .hasMessageContaining("工作区");
    }

    @Test
    void rejectsComposePathEscapingWorkspace() {
        Project project = repoProject();
        project.setComposePath("../outside.yml");

        assertThatThrownBy(() -> resolver.resolve(project, workspace, List.of()))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("越界");
    }

    @Test
    void overrideSubstitutesDoubleBraceAndKeepsDollarPlaceholders() {
        Project project = repoProject();
        project.setComposeMode(ComposeMode.OVERRIDE);
        project.setComposeContent("""
            services:
              web:
                image: {{image.repo}}:${TAG}
                environment:
                  DB_PASSWORD: ${DB_PASSWORD}
                  PORT: "{{app.port}}"
            """);

        ComposeSource source = resolver.resolve(project, null, List.of(
            new RenderedVariable("image.repo", "team/demo", false),
            new RenderedVariable("app.port", "8080", false)));

        assertThat(source.content()).contains("image: team/demo:${TAG}");
        assertThat(source.content()).contains("DB_PASSWORD: ${DB_PASSWORD}");
        assertThat(source.content()).contains("PORT: \"8080\"");
        assertThat(source.fromOverride()).isTrue();
    }

    @Test
    void overrideWithBlankContentFails() {
        Project project = repoProject();
        project.setComposeMode(ComposeMode.OVERRIDE);
        project.setComposeContent("   ");

        assertThatThrownBy(() -> resolver.resolve(project, null, List.of()))
            .isInstanceOf(DeployException.class)
            .hasMessageContaining("composeContent");
    }

    @Test
    void overrideWithUnknownPlaceholderFails() {
        Project project = repoProject();
        project.setComposeMode(ComposeMode.OVERRIDE);
        project.setComposeContent("image: {{image.repo}}");

        assertThatThrownBy(() -> resolver.resolve(project, null, List.of()))
            .isInstanceOf(ConfigRenderException.class)
            .hasMessageContaining("image.repo");
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=PlaceholderTemplateTest,ComposeResolverTest`
Expected: 编译失败，找不到 `PlaceholderTemplate` / `ComposeSource` / `ComposeResolver`

- [ ] **Step 3: 抽 `PlaceholderTemplate` 并让 `CustomTemplateRenderer` 委托**

`PlaceholderTemplate.java`：

```java
package com.local.cicd.config;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {{key}} 平台替换。只认双花括号；${KEY} 是 compose / shell 的语法，原样保留。
 */
public final class PlaceholderTemplate {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([^}]+?)\\s*}}");

    private PlaceholderTemplate() {
    }

    public static String substitute(String template, Map<String, String> values) {
        if (template == null) {
            throw new ConfigRenderException("模板内容不能为空");
        }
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

`CustomTemplateRenderer.java`（整文件替换，行为与 M1 完全一致）：

```java
package com.local.cicd.config;

import com.local.cicd.variable.RenderedVariable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class CustomTemplateRenderer implements ConfigRenderer {

    @Override
    public String render(String template, List<RenderedVariable> variables) {
        Map<String, String> values = new HashMap<>();
        variables.forEach(v -> values.put(v.key(), v.value()));
        return PlaceholderTemplate.substitute(template, values);
    }
}
```

- [ ] **Step 4: 写 `DeployException` / `ComposeSource` / `ComposeResolver`**

`DeployException.java`：

```java
package com.local.cicd.deploy;

public class DeployException extends RuntimeException {

    public DeployException(String message) {
        super(message);
    }

    public DeployException(String message, Throwable cause) {
        super(message, cause);
    }
}
```

`ComposeSource.java`：

```java
package com.local.cicd.deploy;

/**
 * @param origin       来源描述：仓库内相对路径，或 "project.composeContent"
 * @param content      已做 {{key}} 替换（REPO 模式是文件原文）
 * @param fromOverride 是否来自项目覆盖内容
 */
public record ComposeSource(String origin, String content, boolean fromOverride) {
}
```

`ComposeResolver.java`：

```java
package com.local.cicd.deploy;

import com.local.cicd.common.PathGuard;
import com.local.cicd.config.PlaceholderTemplate;
import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.Project;
import com.local.cicd.variable.RenderedVariable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class ComposeResolver {

    /** 部署目录里 compose 的固定文件名，compose 会自动发现它 */
    public static final String DEPLOY_FILE_NAME = "docker-compose.yml";

    /** AGENTS.md 规定的约定查找顺序 */
    static final List<String> CANDIDATES = List.of(
        "docker-compose.yml", "compose.yml", "docker-compose.yaml");

    public ComposeSource resolve(Project project, Path workspace, List<RenderedVariable> variables) {
        if (project.getComposeMode() == ComposeMode.OVERRIDE) {
            return override(project.getComposeContent(), variables);
        }
        return fromRepo(project.getComposePath(), workspace);
    }

    private ComposeSource fromRepo(String composePath, Path workspace) {
        if (workspace == null) {
            throw new DeployException("composeMode=REPO 但工作区不存在，无法读取 compose 文件");
        }
        if (composePath != null && !composePath.isBlank()) {
            Path file = PathGuard.resolveInside(workspace, composePath);
            return new ComposeSource(composePath, read(file), false);
        }
        for (String candidate : CANDIDATES) {
            Path file = PathGuard.resolveInside(workspace, candidate);
            if (Files.isRegularFile(file)) {
                return new ComposeSource(candidate, read(file), false);
            }
        }
        throw new DeployException(
            "仓库里找不到 compose 文件，已依次查找 " + String.join(" → ", CANDIDATES));
    }

    private ComposeSource override(String content, List<RenderedVariable> variables) {
        if (content == null || content.isBlank()) {
            throw new DeployException("composeMode=OVERRIDE 但 composeContent 为空");
        }
        Map<String, String> values = new LinkedHashMap<>();
        variables.forEach(v -> values.put(v.key(), v.value() == null ? "" : v.value()));
        return new ComposeSource("project.composeContent",
            PlaceholderTemplate.substitute(content, values), true);
    }

    private static String read(Path file) {
        if (!Files.isRegularFile(file)) {
            throw new DeployException("compose 文件不存在: " + file);
        }
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new DeployException("读取 compose 文件失败: " + file, e);
        }
    }
}
```

- [ ] **Step 5: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=PlaceholderTemplateTest,ComposeResolverTest,CustomTemplateRendererTest`
Expected: PASS。`CustomTemplateRendererTest`（M1）必须仍然 3 个用例全绿——这是抽取没有改行为的证据。

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/java/com/local/cicd/config backend/src/main/java/com/local/cicd/deploy backend/src/test/java/com/local/cicd/config backend/src/test/java/com/local/cicd/deploy
git commit -m "feat: compose 解析与 {{key}} 占位符共用替换"
```

---

### Task 2: 假 docker 与 compose 命令出口

**Files:**
- Create: `backend/src/test/java/com/local/cicd/support/DockerStub.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/ComposeNames.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/ComposeContainer.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/ComposeService.java`
- Test: `backend/src/test/java/com/local/cicd/deploy/ComposeServiceTest.java`

**Interfaces:**
- Consumes: `CommandRunner.run(CommandSpec, OutputSink)`、`CommandResult`、`CommandSpec`、`OutputSink`（M2）；`CommandResolver.docker()`、`ToolProperties`（M2）
- Produces:
  - `DockerStub.create(Path dir, int exitCode, List<String> stdout) : DockerStub`、`DockerStub.ok(Path, String...)`、`executable() : String`、`calls() : List<Invocation>`、`Invocation(String workDir, String args)`
  - `ComposeNames.projectName(String slug) : String`
  - `ComposeContainer(String name, String service, String state, Integer exitCode)` + `running()`
  - `ComposeService.validate(Path deployDir, String slug, OutputSink sink) : CommandResult`（超时 2 分钟）
  - `ComposeService.up(Path deployDir, String slug, OutputSink sink) : CommandResult`（超时 10 分钟）
  - `ComposeService.ps(Path deployDir, String slug, OutputSink sink) : List<ComposeContainer>`
  - `ComposeService.tail(String output, int maxChars) : String`（静态，供阶段拼错误消息）

- [ ] **Step 1: 写假 docker（`DockerStub`）**

stub 只做三件事：把「工作目录」和「参数」逐行追加到 `docker-argv.log`、按固定退出码退出、按固定内容写 stdout。行为全部**写进脚本正文**（不依赖自定义环境变量），因为 M2 的 `CommandRunner` 只传白名单环境变量。

```java
package com.local.cicd.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;

/**
 * 假 docker 可执行文件。本机没有 Docker，所有 docker 交互都必须指向它。
 *
 * <p>每次调用在 docker-argv.log 里追加两行：第一行是工作目录，第二行是参数原文。
 */
public final class DockerStub {

    private static final boolean WINDOWS =
        System.getProperty("os.name").toLowerCase().contains("win");

    private final Path script;
    private final Path argvLog;

    private DockerStub(Path script, Path argvLog) {
        this.script = script;
        this.argvLog = argvLog;
    }

    public static DockerStub create(Path dir, int exitCode, List<String> stdout) {
        try {
            Files.createDirectories(dir);
            Path argvLog = dir.resolve("docker-argv.log").toAbsolutePath();
            Files.deleteIfExists(argvLog);
            Path script = dir.resolve(WINDOWS ? "docker.cmd" : "docker.sh");
            String body = WINDOWS
                ? windowsScript(argvLog, exitCode, stdout)
                : posixScript(argvLog, exitCode, stdout);
            Files.writeString(script, body, StandardCharsets.UTF_8);
            if (!WINDOWS) {
                Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
            }
            return new DockerStub(script, argvLog);
        } catch (IOException e) {
            throw new IllegalStateException("无法生成 docker stub", e);
        }
    }

    public static DockerStub ok(Path dir, String... stdout) {
        return create(dir, 0, List.of(stdout));
    }

    public String executable() {
        return script.toAbsolutePath().toString();
    }

    public Path argvLog() {
        return argvLog;
    }

    public List<Invocation> calls() {
        if (!Files.exists(argvLog)) {
            return List.of();
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(argvLog, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取 stub 调用记录失败: " + argvLog, e);
        }
        if (lines.size() % 2 != 0) {
            throw new IllegalStateException("stub 调用记录行数为奇数: " + lines);
        }
        List<Invocation> calls = new ArrayList<>();
        for (int i = 0; i < lines.size(); i += 2) {
            calls.add(new Invocation(lines.get(i).trim(), lines.get(i + 1).trim()));
        }
        return calls;
    }

    public List<String> args() {
        return calls().stream().map(Invocation::args).toList();
    }

    private static String windowsScript(Path log, int exitCode, List<String> stdout) {
        StringBuilder sb = new StringBuilder("@echo off\r\n");
        sb.append("echo %CD%>>\"").append(log).append("\"\r\n");
        sb.append("echo %*>>\"").append(log).append("\"\r\n");
        for (String line : stdout) {
            sb.append("echo ").append(line).append("\r\n");
        }
        sb.append("exit /b ").append(exitCode).append("\r\n");
        return sb.toString();
    }

    private static String posixScript(Path log, int exitCode, List<String> stdout) {
        String quoted = "'" + log.toString().replace("'", "'\\''") + "'";
        StringBuilder sb = new StringBuilder("#!/bin/sh\n");
        sb.append("pwd >> ").append(quoted).append('\n');
        sb.append("printf '%s\\n' \"$*\" >> ").append(quoted).append('\n');
        for (String line : stdout) {
            sb.append("printf '%s\\n' '")
                .append(line.replace("'", "'\\''"))
                .append("'\n");
        }
        sb.append("exit ").append(exitCode).append('\n');
        return sb.toString();
    }

    public record Invocation(String workDir, String args) {
    }
}
```

- [ ] **Step 2: 写失败测试**

`ComposeServiceTest.java`：

```java
package com.local.cicd.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.support.DockerStub;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ComposeServiceTest {

    @TempDir
    Path tmp;

    private ComposeService service(DockerStub stub) {
        return new ComposeService(
            new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, stub.executable())),
            new ObjectMapper());
    }

    private Path deployDir() throws IOException {
        return Files.createDirectories(tmp.resolve("deploy").resolve("demo"));
    }

    @Test
    void validateRunsConfigQuietInsideDeployDirectory() throws IOException {
        DockerStub stub = DockerStub.ok(tmp.resolve("bin-a"));
        Path dir = deployDir();

        CommandResult result = service(stub).validate(dir, "demo", line -> { });

        assertThat(result.success()).isTrue();
        assertThat(stub.args()).containsExactly("compose -p demo config -q");
        assertThat(Path.of(stub.calls().get(0).workDir()).normalize())
            .isEqualTo(dir.toAbsolutePath().normalize());
    }

    @Test
    void validateSurfacesNonZeroExitWithoutThrowing() throws IOException {
        DockerStub stub = DockerStub.create(tmp.resolve("bin-b"), 3, List.of());

        CommandResult result = service(stub).validate(deployDir(), "demo", line -> { });

        assertThat(result.success()).isFalse();
        assertThat(result.exitCode()).isEqualTo(3);
    }

    @Test
    void upUsesDetachedModeAndRemoveOrphans() throws IOException {
        DockerStub stub = DockerStub.ok(tmp.resolve("bin-c"));

        CommandResult result = service(stub).up(deployDir(), "demo", line -> { });

        assertThat(result.success()).isTrue();
        assertThat(stub.args()).containsExactly("compose -p demo up -d --remove-orphans");
    }

    @Test
    void psParsesOneJsonObjectPerLine() throws IOException {
        DockerStub stub = DockerStub.ok(tmp.resolve("bin-d"),
            """
            {"Name":"demo-web-1","Service":"web","State":"running"}""",
            """
            {"Name":"demo-db-1","Service":"db","State":"exited","ExitCode":1}""");

        List<ComposeContainer> containers = service(stub).ps(deployDir(), "demo", line -> { });

        assertThat(stub.args()).containsExactly("compose -p demo ps --format json");
        assertThat(containers).hasSize(2);
        assertThat(containers.get(0).name()).isEqualTo("demo-web-1");
        assertThat(containers.get(0).running()).isTrue();
        assertThat(containers.get(1).running()).isFalse();
        assertThat(containers.get(1).exitCode()).isEqualTo(1);
    }

    @Test
    void psSkipsUnparseableLinesAndKeepsTheRest() throws IOException {
        DockerStub stub = DockerStub.ok(tmp.resolve("bin-e"),
            "warning: something odd",
            """
            {"Name":"demo-web-1","Service":"web","State":"running"}""");
        List<String> logged = new ArrayList<>();

        List<ComposeContainer> containers = service(stub).ps(deployDir(), "demo", logged::add);

        assertThat(containers).hasSize(1);
        assertThat(logged).anyMatch(line -> line.contains("跳过"));
    }

    @Test
    void psFailsLoudlyWhenComposeFails() throws IOException {
        DockerStub stub = DockerStub.create(tmp.resolve("bin-f"), 1, List.of());

        assertThatThrownBy(() -> service(stub).ps(deployDir(), "demo", line -> { }))
            .isInstanceOf(DeployException.class)
            .hasMessageContaining("ps");
    }

    @Test
    void normalizesNonAsciiSlugIntoAValidComposeProjectName() throws IOException {
        DockerStub stub = DockerStub.ok(tmp.resolve("bin-g"));

        service(stub).up(deployDir(), "订单服务", line -> { });

        assertThat(stub.args().get(0)).startsWith("compose -p project-");
        assertThat(stub.args().get(0)).endsWith(" up -d --remove-orphans");
    }

    @Test
    void tailKeepsOnlyTheEndOfTheOutput() {
        assertThat(ComposeService.tail("a".repeat(50), 10)).isEqualTo("a".repeat(10));
        assertThat(ComposeService.tail(null, 10)).isEmpty();
    }
}
```

- [ ] **Step 3: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=ComposeServiceTest`
Expected: 编译失败，找不到 `DockerStub` / `ComposeService` / `ComposeContainer`

- [ ] **Step 4: 写 `ComposeNames` 与 `ComposeContainer`**

`ComposeNames.java`：

```java
package com.local.cicd.deploy;

import java.util.Locale;

/**
 * compose 的项目名只接受 [a-z0-9-_]（首字符必须是字母或数字）。
 * 正常 ASCII slug 原样返回，命令与设计稿完全一致；含非 ASCII 字符时才归一化。
 */
public final class ComposeNames {

    private static final int MAX = 63;

    private ComposeNames() {
    }

    public static String projectName(String slug) {
        String cleaned = slug == null
            ? ""
            : slug.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "-");
        cleaned = cleaned.replaceAll("^[^a-z0-9]+", "");
        if (cleaned.isEmpty()) {
            return "project-" + Integer.toHexString(String.valueOf(slug).hashCode());
        }
        return cleaned.length() > MAX ? cleaned.substring(0, MAX) : cleaned;
    }
}
```

`ComposeContainer.java`：

```java
package com.local.cicd.deploy;

public record ComposeContainer(String name, String service, String state, Integer exitCode) {

    public boolean running() {
        return "running".equalsIgnoreCase(state);
    }

    public String describe() {
        String suffix = exitCode == null ? "" : ", exit=" + exitCode;
        return name + "(" + state + suffix + ")";
    }
}
```

- [ ] **Step 5: 写 `ComposeService`**

```java
package com.local.cicd.deploy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandRunner;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.exec.OutputSink;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * docker compose 的唯一出口。所有命令都是 argv 数组，工作目录固定为部署目录。
 */
@Component
public class ComposeService {

    static final Duration CONFIG_TIMEOUT = Duration.ofMinutes(2);
    static final Duration UP_TIMEOUT = Duration.ofMinutes(10);
    static final Duration PS_TIMEOUT = Duration.ofSeconds(60);

    private final CommandRunner runner;
    private final CommandResolver resolver;
    private final ObjectMapper json;

    public ComposeService(CommandRunner runner, CommandResolver resolver, ObjectMapper json) {
        this.runner = runner;
        this.resolver = resolver;
        this.json = json;
    }

    /** docker compose -p {slug} config -q */
    public CommandResult validate(Path deployDir, String slug, OutputSink sink) {
        return run(deployDir, slug, List.of("config", "-q"), CONFIG_TIMEOUT, sink);
    }

    /** docker compose -p {slug} up -d --remove-orphans */
    public CommandResult up(Path deployDir, String slug, OutputSink sink) {
        return run(deployDir, slug, List.of("up", "-d", "--remove-orphans"), UP_TIMEOUT, sink);
    }

    /** docker compose -p {slug} ps --format json */
    public List<ComposeContainer> ps(Path deployDir, String slug, OutputSink sink) {
        CommandResult result = run(deployDir, slug,
            List.of("ps", "--format", "json"), PS_TIMEOUT, sink);
        if (!result.success()) {
            throw new DeployException("docker compose ps 失败 (exit=" + result.exitCode() + "): "
                + tail(result.output(), 800));
        }
        return parse(result.output(), sink);
    }

    private CommandResult run(Path deployDir, String slug, List<String> args,
                              Duration timeout, OutputSink sink) {
        List<String> argv = new ArrayList<>();
        argv.add(resolver.docker());
        argv.add("compose");
        argv.add("-p");
        argv.add(ComposeNames.projectName(slug));
        argv.addAll(args);
        return runner.run(new CommandSpec(argv, deployDir, Map.of(), timeout), sink);
    }

    private List<ComposeContainer> parse(String output, OutputSink sink) {
        List<ComposeContainer> containers = new ArrayList<>();
        if (output == null || output.isBlank()) {
            return containers;
        }
        for (String raw : output.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            try {
                JsonNode node = json.readTree(line);
                containers.add(new ComposeContainer(
                    text(node, "Name"),
                    text(node, "Service"),
                    text(node, "State"),
                    node.hasNonNull("ExitCode") ? node.get("ExitCode").asInt() : null));
            } catch (Exception e) {
                sink.accept("跳过无法解析的 compose ps 输出: " + line);
            }
        }
        return containers;
    }

    private static String text(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.get(field).asText() : "";
    }

    public static String tail(String output, int maxChars) {
        if (output == null) {
            return "";
        }
        String trimmed = output.strip();
        return trimmed.length() <= maxChars
            ? trimmed
            : trimmed.substring(trimmed.length() - maxChars);
    }
}
```

`split("\\R")` 是必要的：Windows 上 stub 的 `echo` 输出 CRLF，Linux 上是 LF，统一按任意换行切分。

- [ ] **Step 6: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=ComposeServiceTest`
Expected: PASS（8 个用例）。若 `Path.of(workDir)` 断言在 macOS/Linux 上因 `/tmp` 符号链接失败，改用 `dir.toRealPath()` 比较——**不要**放宽成字符串 `endsWith`。

- [ ] **Step 7: Commit**

```bash
git add backend/src/main/java/com/local/cicd/deploy backend/src/test/java/com/local/cicd/deploy backend/src/test/java/com/local/cicd/support/DockerStub.java
git commit -m "feat: docker compose 命令出口与假 docker 测试工具"
```

### Task 3: `DEPLOY` 锚点配置落盘

**Files:**
- Create: `backend/src/main/java/com/local/cicd/deploy/DeployConfigWriter.java`
- Test: `backend/src/test/java/com/local/cicd/deploy/DeployConfigWriterTest.java`

**Interfaces:**
- Consumes: `ConfigOutput` / `ConfigOutputService` / `RendererRegistry` / `RenderedVariable`（M1）、`PathGuard`（M1）、`Masker`（M1）
- Produces:
  - `DeployConfigWriter.write(Path deployDir, List<ConfigOutput> outputs, List<RenderedVariable> variables) : List<WrittenFile>`
  - `DeployConfigWriter.WrittenFile(String name, String targetPath, String maskedContent)`（**只有脱敏内容**，真实内容只落盘不返回，避免顺手打日志泄漏）
  - `DeployConfigWriter.mask(List<RenderedVariable>) : List<RenderedVariable>`
  - `DeployConfigWriter.scrub(String text, List<RenderedVariable>) : String`（把已知敏感值在任意文本里替换成 `********`，作为快照兜底）
  - `DeployConfigWriter.writeText(Path target, String content)`（包级可见，UTF-8 + 建父目录）

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.common.ApiException;
import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigFormat;
import com.local.cicd.config.ConfigOutput;
import com.local.cicd.config.RendererRegistry;
import com.local.cicd.variable.RenderedVariable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DeployConfigWriterTest {

    @TempDir
    Path deployDir;

    private final DeployConfigWriter writer = new DeployConfigWriter(new RendererRegistry());

    private List<RenderedVariable> variables() {
        return List.of(
            new RenderedVariable("spring.datasource.password", "db-pass", true),
            new RenderedVariable("app.port", "8080", false));
    }

    private ConfigOutput output(String name, ConfigFormat format, String targetPath, String template) {
        ConfigOutput o = new ConfigOutput();
        o.setName(name);
        o.setFormat(format);
        o.setAnchor(ConfigAnchor.DEPLOY);
        o.setTargetPath(targetPath);
        o.setTemplate(template);
        o.setEnabled(true);
        o.setSort(0);
        return o;
    }

    @Test
    void writesRealSecretValuesToDiskButMasksTheSnapshot() throws IOException {
        List<DeployConfigWriter.WrittenFile> files = writer.write(deployDir,
            List.of(output("prod-yml", ConfigFormat.YML, "config/application-prod.yml", null)),
            variables());

        String onDisk = Files.readString(deployDir.resolve("config/application-prod.yml"));
        assertThat(onDisk).contains("password: db-pass");
        assertThat(onDisk).contains("port: '8080'");

        assertThat(files).hasSize(1);
        assertThat(files.get(0).targetPath()).isEqualTo("config/application-prod.yml");
        assertThat(files.get(0).maskedContent())
            .contains("password: '********'")
            .doesNotContain("db-pass");
    }

    @Test
    void writesEnvOutputWithUpperSnakeKeys() throws IOException {
        writer.write(deployDir,
            List.of(output("env", ConfigFormat.ENV, ".env", null)), variables());

        assertThat(Files.readString(deployDir.resolve(".env")))
            .isEqualTo("APP_PORT=8080\nSPRING_DATASOURCE_PASSWORD=db-pass\n");
    }

    @Test
    void writesCustomTemplateInsideDeployDirectory() throws IOException {
        writer.write(deployDir,
            List.of(output("custom", ConfigFormat.CUSTOM, "conf/app.conf",
                "port={{app.port}}\n")), variables());

        assertThat(Files.readString(deployDir.resolve("conf/app.conf"))).isEqualTo("port=8080\n");
    }

    @Test
    void usesLfOnlyEvenOnWindows() throws IOException {
        writer.write(deployDir,
            List.of(output("prop", ConfigFormat.PROPERTIES, "config/app.properties", null)),
            variables());

        assertThat(Files.readString(deployDir.resolve("config/app.properties")))
            .doesNotContain("\r");
    }

    @Test
    void rejectsTargetPathEscapingDeployDirectory() {
        assertThatThrownBy(() -> writer.write(deployDir,
            List.of(output("bad", ConfigFormat.ENV, "../outside.env", null)), variables()))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("越界");
    }

    @Test
    void scrubReplacesKnownSecretValuesAnywhere() {
        String scrubbed = DeployConfigWriter.scrub(
            "password=db-pass\nurl=jdbc:mysql://db/x", variables());

        assertThat(scrubbed).contains("password=********").doesNotContain("db-pass");
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=DeployConfigWriterTest`
Expected: 编译失败，找不到 `DeployConfigWriter`

- [ ] **Step 3: 写实现**

```java
package com.local.cicd.deploy;

import com.local.cicd.common.Masker;
import com.local.cicd.common.PathGuard;
import com.local.cicd.config.ConfigOutput;
import com.local.cicd.config.RendererRegistry;
import com.local.cicd.variable.RenderedVariable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 把 anchor=DEPLOY 的配置输出渲染到部署目录。文件里是真实值，快照里是脱敏值。
 */
@Component
public class DeployConfigWriter {

    private final RendererRegistry renderers;

    public DeployConfigWriter(RendererRegistry renderers) {
        this.renderers = renderers;
    }

    public List<WrittenFile> write(Path deployDir, List<ConfigOutput> outputs,
                                   List<RenderedVariable> variables) {
        Path base = deployDir.toAbsolutePath().normalize();
        List<WrittenFile> written = new ArrayList<>();
        for (ConfigOutput output : outputs) {
            Path target = PathGuard.resolveInside(base, output.getTargetPath());
            writeText(target, renderers.rendererFor(output.getFormat())
                .render(output.getTemplate(), variables));
            written.add(new WrittenFile(output.getName(), output.getTargetPath(),
                renderers.rendererFor(output.getFormat())
                    .render(output.getTemplate(), mask(variables))));
        }
        return written;
    }

    public static List<RenderedVariable> mask(List<RenderedVariable> variables) {
        return variables.stream()
            .map(v -> v.secret()
                ? new RenderedVariable(v.key(), Masker.mask(v.value()), true)
                : v)
            .toList();
    }

    /** 兜底：不论文本怎么来的，已知敏感值一律替换掉 */
    public static String scrub(String text, List<RenderedVariable> variables) {
        if (text == null) {
            return null;
        }
        String out = text;
        for (RenderedVariable variable : variables) {
            if (variable.secret() && variable.value() != null && !variable.value().isEmpty()) {
                out = out.replace(variable.value(), Masker.MASK);
            }
        }
        return out;
    }

    static void writeText(Path target, String content) {
        try {
            Files.createDirectories(target.getParent());
            Files.writeString(target, content, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw new DeployException("写入文件失败: " + target, e);
        }
    }

    public record WrittenFile(String name, String targetPath, String maskedContent) {
    }
}
```

`content` 里已经是 `\n`（渲染器只用 `\n`），`Files.writeString` 不做换行转换，所以 Windows 上落盘仍是 LF。

- [ ] **Step 4: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=DeployConfigWriterTest`
Expected: PASS（6 个用例）。若 YAML 渲染器把 `8080` 引起来（SnakeYAML 对数字字符串的处理），按实际输出调整断言——断言的是「真实值在文件里、脱敏值在快照里」，不要为了断言去改渲染器。

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/local/cicd/deploy/DeployConfigWriter.java backend/src/test/java/com/local/cicd/deploy/DeployConfigWriterTest.java
git commit -m "feat: DEPLOY 锚点配置渲染落盘与快照脱敏"
```

---

### Task 4: `.env` 生成与合并

**Files:**
- Create: `backend/src/main/java/com/local/cicd/deploy/EnvFileWriter.java`
- Test: `backend/src/test/java/com/local/cicd/deploy/EnvFileWriterTest.java`

**Interfaces:**
- Consumes: `RendererRegistry`（M1，取 `ENV` 渲染器）、`RenderedVariable`、`DeployConfigWriter.mask/scrub/writeText`
- Produces:
  - `EnvFileWriter.FILE_NAME = ".env"`
  - `EnvFileWriter.write(Path deployDir, List<RenderedVariable> variables, String envName) : EnvFile`
  - `EnvFileWriter.EnvFile(Path path, String maskedContent)`
  - `EnvFileWriter.merge(String existing, String rendered) : String`（包级可见，纯函数，供测试）

规则：

- 自动补 `SPRING_PROFILES_ACTIVE={envName}`；用户变量表里的 `spring.profiles.active` 会被丢弃，平台值优先（否则 `application-prod.yml` 可能不被加载）
- 已有 `.env` 里**未被变量表覆盖**的键、注释、空行原样保留（合并，不是整文件覆盖）
- 已被变量表覆盖的键：第一次出现的位置就地替换，重复出现的行删掉
- 值转义完全复用 `EnvRenderer`（含空格/特殊字符加引号），不自己写一套

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.config.RendererRegistry;
import com.local.cicd.variable.RenderedVariable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EnvFileWriterTest {

    @TempDir
    Path deployDir;

    private final EnvFileWriter writer = new EnvFileWriter(new RendererRegistry());

    private List<RenderedVariable> variables() {
        return List.of(
            new RenderedVariable("spring.datasource.password", "db-pass", true),
            new RenderedVariable("app.port", "8080", false));
    }

    @Test
    void createsEnvFileWithProfileActive() throws IOException {
        EnvFileWriter.EnvFile env = writer.write(deployDir, variables(), "prod");

        assertThat(Files.readString(env.path())).isEqualTo("""
            APP_PORT=8080
            SPRING_DATASOURCE_PASSWORD=db-pass
            SPRING_PROFILES_ACTIVE=prod
            """);
        assertThat(env.maskedContent()).contains("SPRING_DATASOURCE_PASSWORD=\"********\"");
    }

    @Test
    void defaultsProfileToProdWhenEnvNameBlank() throws IOException {
        EnvFileWriter.EnvFile env = writer.write(deployDir, List.of(), "  ");

        assertThat(Files.readString(env.path())).isEqualTo("SPRING_PROFILES_ACTIVE=prod\n");
    }

    @Test
    void keepsKeysAndCommentsThatAreNotInTheVariableTable() throws IOException {
        Files.writeString(deployDir.resolve(".env"), """
            # 手工维护：compose 变量替换用
            DB_HOST=mysql
            APP_PORT=1
            """);

        writer.write(deployDir, variables(), "prod");

        assertThat(Files.readString(deployDir.resolve(".env"))).isEqualTo("""
            # 手工维护：compose 变量替换用
            DB_HOST=mysql
            APP_PORT=8080
            SPRING_DATASOURCE_PASSWORD=db-pass
            SPRING_PROFILES_ACTIVE=prod
            """);
    }

    @Test
    void overridesUserDefinedProfileActive() throws IOException {
        Files.writeString(deployDir.resolve(".env"), "SPRING_PROFILES_ACTIVE=dev\n");

        writer.write(deployDir, List.of(
            new RenderedVariable("spring.profiles.active", "dev", false)), "prod");

        assertThat(Files.readString(deployDir.resolve(".env")))
            .isEqualTo("SPRING_PROFILES_ACTIVE=prod\n");
    }

    @Test
    void collapsesDuplicateKeysToTheLastWrittenLine() throws IOException {
        Files.writeString(deployDir.resolve(".env"), "APP_PORT=1\nAPP_PORT=2\nOTHER=keep\n");

        writer.write(deployDir, List.of(new RenderedVariable("app.port", "8080", false)), "prod");

        assertThat(Files.readString(deployDir.resolve(".env"))).isEqualTo("""
            APP_PORT=8080
            OTHER=keep
            SPRING_PROFILES_ACTIVE=prod
            """);
    }

    @Test
    void normalizesCrlfFileBeforeMerging() throws IOException {
        Files.writeString(deployDir.resolve(".env"), "DB_HOST=mysql\r\nAPP_PORT=1\r\n");

        writer.write(deployDir, List.of(new RenderedVariable("app.port", "8080", false)), "prod");

        assertThat(Files.readString(deployDir.resolve(".env")))
            .doesNotContain("\r")
            .contains("DB_HOST=mysql\nAPP_PORT=8080\nSPRING_PROFILES_ACTIVE=prod\n");
    }

    @Test
    void quotesValuesThatNeedQuoting() throws IOException {
        writer.write(deployDir,
            List.of(new RenderedVariable("app.name", "my shop", false)), "prod");

        assertThat(Files.readString(deployDir.resolve(".env")))
            .contains("APP_NAME=\"my shop\"");
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=EnvFileWriterTest`
Expected: 编译失败，找不到 `EnvFileWriter`

- [ ] **Step 3: 写实现**

```java
package com.local.cicd.deploy;

import com.local.cicd.config.ConfigFormat;
import com.local.cicd.config.RendererRegistry;
import com.local.cicd.variable.RenderedVariable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 生成/合并部署目录的 .env。.env 是给 compose 做变量替换用的，
 * 与 env_file（把变量注入容器环境）是两回事，不要混。
 */
@Component
public class EnvFileWriter {

    public static final String FILE_NAME = ".env";

    private static final String PROFILE_KEY = "spring.profiles.active";
    private static final String DEFAULT_PROFILE = "prod";

    private final RendererRegistry renderers;

    public EnvFileWriter(RendererRegistry renderers) {
        this.renderers = renderers;
    }

    public EnvFile write(Path deployDir, List<RenderedVariable> variables, String envName) {
        String profile = envName == null || envName.isBlank() ? DEFAULT_PROFILE : envName.trim();

        List<RenderedVariable> effective = new ArrayList<>();
        for (RenderedVariable variable : variables) {
            if (!PROFILE_KEY.equals(variable.key())) {
                effective.add(variable);
            }
        }
        effective.add(new RenderedVariable(PROFILE_KEY, profile, false));

        String rendered = render(renderers, effective);
        Path file = deployDir.resolve(FILE_NAME);
        String existing = readIfExists(file);
        DeployConfigWriter.writeText(file, merge(existing, rendered));

        String masked = DeployConfigWriter.scrub(
            merge(existing, render(renderers, DeployConfigWriter.mask(effective))), variables);
        return new EnvFile(file, masked);
    }

    private static String render(RendererRegistry renderers, List<RenderedVariable> variables) {
        return renderers.rendererFor(ConfigFormat.ENV).render(null, variables);
    }

    static String merge(String existing, String rendered) {
        Map<String, String> pending = entries(rendered);
        List<String> lines = new ArrayList<>();
        Set<String> replaced = new LinkedHashSet<>();

        for (String line : normalize(existing).split("\n", -1)) {
            String key = keyOf(line);
            if (key == null || !pending.containsKey(key)) {
                lines.add(line);
            } else if (replaced.add(key)) {
                lines.add(pending.get(key));
            }
        }
        pending.forEach((key, line) -> {
            if (!replaced.contains(key)) {
                lines.add(line);
            }
        });

        while (!lines.isEmpty() && lines.get(lines.size() - 1).isBlank()) {
            lines.remove(lines.size() - 1);
        }
        StringBuilder out = new StringBuilder();
        lines.forEach(line -> out.append(line).append('\n'));
        return out.toString();
    }

    private static Map<String, String> entries(String content) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String line : normalize(content).split("\n", -1)) {
            String key = keyOf(line);
            if (key != null) {
                map.putIfAbsent(key, line);
            }
        }
        return map;
    }

    private static String keyOf(String line) {
        if (line == null) {
            return null;
        }
        String trimmed = line.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("#")) {
            return null;
        }
        int equals = trimmed.indexOf('=');
        return equals <= 0 ? null : trimmed.substring(0, equals).trim();
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static String readIfExists(Path file) {
        if (!Files.isRegularFile(file)) {
            return "";
        }
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new DeployException("读取 .env 失败: " + file, e);
        }
    }

    public record EnvFile(Path path, String maskedContent) {
    }
}
```

- [ ] **Step 4: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=EnvFileWriterTest`
Expected: PASS（7 个用例）

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/local/cicd/deploy/EnvFileWriter.java backend/src/test/java/com/local/cicd/deploy/EnvFileWriterTest.java
git commit -m "feat: .env 生成与增量合并"
```

---

### Task 5: 部署目录一次写全 + `PrepareStage`

**Files:**
- Create: `backend/src/main/java/com/local/cicd/deploy/DeployPaths.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/DeployStatus.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/DeployRecord.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/DeployRecordRepository.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/DeployRecordService.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/DeployDirectoryWriter.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/PrepareStage.java`
- Create: `backend/src/test/java/com/local/cicd/support/TestCicdProperties.java`
- Create: `backend/src/test/java/com/local/cicd/support/BuildFixture.java`
- Test: `backend/src/test/java/com/local/cicd/deploy/PrepareStageIT.java`

**Interfaces:**
- Consumes: `Stage` / `StageType.PREPARE` / `StageResult` / `BuildContext` / `BuildLog`（M3）、`VariableService.loadForRender`、`ConfigOutputService.enabledFor`、`CicdProperties.home()`
- Produces:
  - `DeployPaths.deployDir(String slug) : Path`、`workspaceDir(String slug, long buildNo) : Path`、`home() : Path`
  - `DeployStatus { PREPARED, SUCCESS, WARNING, FAILED, SKIPPED }`
  - `DeployRecordService.start(long projectId, long buildId, String imageRef, String configSnapshot, String composeSnapshot) : DeployRecord`
  - `DeployRecordService.finish(long projectId, long buildId, String imageRef, DeployStatus status, String message) : DeployRecord`
  - `DeployRecordService.list(long projectId) : List<DeployRecord>`
  - `DeployDirectoryWriter.write(Project, ResolvedProjectSettings, ComposeSource, ComposeSource, List<RenderedVariable>) : Result`
  - `DeployDirectoryWriter.Result(Path deployDir, Path composeFile, String composeOrigin, String configSnapshot, String composeSnapshot)`
  - `PrepareStage implements Stage`，`type() == StageType.PREPARE`，把部署目录写进 `ctx.setDeployDir(...)`

- [ ] **Step 1: 写测试支撑件**

`TestCicdProperties.java`（按共享契约 §7 的 M3 构造顺序，别用 M1 的两参数构造）：

```java
package com.local.cicd.support;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.exec.ToolProperties;
import java.nio.file.Path;

public final class TestCicdProperties {

    public static final String TEST_KEY = "Y2ljZC10ZXN0LWtleS0wMTIzNDU2Nzg5YWJjZGVmZ2g=";

    private TestCicdProperties() {
    }

    public static CicdProperties of(Path home) {
        return new CicdProperties(home.toString(), TEST_KEY, "Asia/Shanghai",
            2, 30, 5, "", new ToolProperties(null, null, null));
    }
}
```

`RecordingBuildLog` 不由本计划创建——M3 Task 7 已在 `backend/src/test/java/com/local/cicd/support/RecordingBuildLog.java` 提供，包路径 `com.local.cicd.build.log.BuildLog`。本计划的测试直接 `import com.local.cicd.support.RecordingBuildLog;`。

`BuildFixture.java`（`deploy_record.build_id` 有外键，必须有 build 行）：

```java
package com.local.cicd.support;

import java.time.LocalDateTime;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 往 build 表插一条最小记录，只为满足 deploy_record 的外键与重部署读 image_ref。
 * 若 M3 的 build 表还有其它 NOT NULL 列，在这里补默认值——不要改业务代码，也不要改表。
 */
public final class BuildFixture {

    private BuildFixture() {
    }

    public static long insert(JdbcTemplate jdbc, long projectId, long buildNo, String imageRef) {
        jdbc.update("""
            insert into build (project_id, build_no, status, trigger_type, trigger_by, branch,
                               commit_sha, commit_message, pom_version, tag_name, image_ref,
                               log_path, started_at)
            values (?, ?, 'SUCCESS', 'MANUAL', 'test', 'main', ?, 'test commit', '1.0.0', ?, ?, ?, ?)
            """,
            projectId,
            buildNo,
            "0".repeat(40),
            "v1.0.0-000101-" + String.format("%02d", buildNo),
            imageRef,
            "/tmp/cicd-test/build-" + buildNo + ".log",
            LocalDateTime.now());
        return jdbc.queryForObject(
            "select id from build where project_id = ? and build_no = ?",
            Long.class, projectId, buildNo);
    }
}
```

- [ ] **Step 2: 写失败测试**

`PrepareStageIT.java`：

```java
package com.local.cicd.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.local.cicd.build.BuildContext;
import com.local.cicd.build.StageResult;
import com.local.cicd.build.StageStatus;
import com.local.cicd.build.EffectiveSettings;
import com.local.cicd.build.EffectiveSettingsFactory;
import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigFormat;
import com.local.cicd.config.ConfigOutputService;
import com.local.cicd.config.RendererRegistry;
import com.local.cicd.config.dto.ConfigOutputRequest;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.support.BuildFixture;
import com.local.cicd.support.DockerStub;
import com.local.cicd.support.RecordingBuildLog;
import com.local.cicd.support.TestCicdProperties;
import com.local.cicd.variable.VariableService;
import com.local.cicd.variable.dto.VariableRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class PrepareStageIT extends AbstractIntegrationTest {

    @Autowired
    ProjectService projectService;

    @Autowired
    VariableService variableService;

    @Autowired
    ConfigOutputService configOutputService;

    @Autowired
    DeployRecordRepository deployRecordRepository;

    @Autowired
    JdbcTemplate jdbc;

    @TempDir
    Path home;

    private PrepareStage stage(DockerStub stub) {
        RendererRegistry renderers = new RendererRegistry();
        return new PrepareStage(
            variableService,
            new ComposeResolver(),
            new DeployDirectoryWriter(
                new DeployPaths(TestCicdProperties.of(home)),
                configOutputService,
                new DeployConfigWriter(renderers),
                new EnvFileWriter(renderers)),
            new ComposeService(
                new ProcessCommandRunner(),
                new CommandResolver(new ToolProperties(null, null, stub.executable())),
                new ObjectMapper()),
            new DeployRecordService(deployRecordRepository, projectService));
    }

    private Project createProject(String name, ComposeMode mode, String composeContent) {
        return projectService.create(new ProjectRequest(
            name, "https://example.com/demo.git", null, "main", null, null, null,
            false, null, null, null, null, null,
            mode, composeContent, null, true, null));
    }

    private BuildContext context(Project project, long buildId, Path workspace, Path logDir) {
        ResolvedProjectSettings settings = new ProjectSettingsResolver().resolve(project, null);
        EffectiveSettings effective = new EffectiveSettingsFactory(TestCicdProperties.of(home))
            .create(settings);
        BuildContext ctx = new BuildContext(buildId, 1L, project, settings, effective, "main",
            "0".repeat(40), new RecordingBuildLog(logDir));
        ctx.setWorkspace(workspace);
        ctx.setImageRef(settings.imageRepo() + ":v1.0.0-000101-01");
        return ctx;
    }

    private void seedVariablesAndOutput(long projectId) {
        variableService.upsert(projectId,
            new VariableRequest("spring.datasource.password", "db-pass", true, null));
        variableService.upsert(projectId, new VariableRequest("app.port", "8080", false, null));
        configOutputService.create(projectId, new ConfigOutputRequest("prod-yml",
            ConfigFormat.YML, ConfigAnchor.DEPLOY, "config/application-prod.yml", null, true, 0));
    }

    @Test
    void preparesDeployDirectoryAndWritesMaskedSnapshot() throws Exception {
        Project project = createProject("Deploy Demo", ComposeMode.REPO, null);
        seedVariablesAndOutput(project.getId());

        Path workspace = Files.createDirectories(home.resolve("ws"));
        Files.writeString(workspace.resolve("docker-compose.yml"),
            "services:\n  web:\n    image: demo:1\n    env_file:\n      - .env\n");

        long buildId = BuildFixture.insert(jdbc, project.getId(), 1L, "demo:v1.0.0-000101-01");
        DockerStub stub = DockerStub.ok(home.resolve("bin"));
        BuildContext ctx = context(project, buildId, workspace, home);

        StageResult result = stage(stub).run(ctx);

        assertThat(result.status()).isEqualTo(StageStatus.SUCCESS);

        Path deployDir = home.resolve("deploy").resolve(project.getSlug());
        assertThat(ctx.getDeployDir()).isEqualTo(deployDir);
        assertThat(Files.readString(deployDir.resolve("docker-compose.yml")))
            .contains("image: demo:1");
        assertThat(Files.readString(deployDir.resolve("config/application-prod.yml")))
            .contains("password: db-pass");
        assertThat(Files.readString(deployDir.resolve(".env")))
            .contains("SPRING_PROFILES_ACTIVE=prod")
            .contains("SPRING_DATASOURCE_PASSWORD=db-pass")
            .contains("APP_PORT=8080");

        assertThat(stub.args()).containsExactly(
            "compose -p " + project.getSlug() + " config -q");

        List<DeployRecord> records = deployRecordRepository.findByProjectIdOrderByIdDesc(project.getId());
        assertThat(records).hasSize(1);
        DeployRecord record = records.get(0);
        assertThat(record.getBuildId()).isEqualTo(buildId);
        assertThat(record.getStatus()).isEqualTo(DeployStatus.PREPARED);
        assertThat(record.getImageRef()).isEqualTo("demo:v1.0.0-000101-01");
        assertThat(record.getConfigSnapshot())
            .contains("SPRING_DATASOURCE_PASSWORD=\"********\"")
            .contains("### config/application-prod.yml")
            .doesNotContain("db-pass");
        assertThat(record.getComposeSnapshot()).contains("image: demo:1");
        assertThat(record.getComposeSnapshot()).doesNotContain("db-pass");
    }

    @Test
    void overrideComposeIsRenderedAndCopiedIntoDeployDirectory() throws Exception {
        Project project = createProject("Override Demo", ComposeMode.OVERRIDE,
            "services:\n  web:\n    image: {{image.repo}}:${TAG}\n");
        seedVariablesAndOutput(project.getId());

        Path workspace = Files.createDirectories(home.resolve("ws2"));
        Files.writeString(workspace.resolve("docker-compose.yml"), "services:\n  stale: {}\n");

        long buildId = BuildFixture.insert(jdbc, project.getId(), 2L, "override-demo:1");
        DockerStub stub = DockerStub.ok(home.resolve("bin-2"));
        BuildContext ctx = context(project, buildId, workspace, home);

        stage(stub).run(ctx);

        String compose = Files.readString(
            home.resolve("deploy").resolve(project.getSlug()).resolve("docker-compose.yml"));
        assertThat(compose).contains("image: override-demo:${TAG}");
        assertThat(compose).doesNotContain("{{");
    }

    @Test
    void failsWhenComposeValidationFailsAndWritesNoRecord() throws Exception {
        Project project = createProject("Bad Compose", ComposeMode.OVERRIDE,
            "services:\n  web:\n    image: demo:1\n");
        Path workspace = Files.createDirectories(home.resolve("ws3"));
        long buildId = BuildFixture.insert(jdbc, project.getId(), 3L, "bad-compose:1");

        DockerStub stub = DockerStub.create(home.resolve("bin-3"), 3, List.of());
        BuildContext ctx = context(project, buildId, workspace, home);

        assertThatThrownBy(() -> stage(stub).run(ctx))
            .isInstanceOf(DeployException.class)
            .hasMessageContaining("config")
            .hasMessageContaining("exit=3");

        assertThat(stub.args()).hasSize(1);
        assertThat(deployRecordRepository.findByProjectIdOrderByIdDesc(project.getId())).isEmpty();
    }

    @Test
    void failsBeforeCallingDockerWhenRepoHasNoComposeFile() throws Exception {
        Project project = createProject("No Compose", ComposeMode.REPO, null);
        Path workspace = Files.createDirectories(home.resolve("ws4"));
        long buildId = BuildFixture.insert(jdbc, project.getId(), 4L, "no-compose:1");

        DockerStub stub = DockerStub.ok(home.resolve("bin-4"));
        BuildContext ctx = context(project, buildId, workspace, home);

        assertThatThrownBy(() -> stage(stub).run(ctx))
            .isInstanceOf(DeployException.class)
            .hasMessageContaining("compose.yml");

        assertThat(stub.calls()).isEmpty();
    }
}
```

- [ ] **Step 3: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=PrepareStageIT`
Expected: 编译失败，找不到 `DeployPaths` / `DeployRecord` / `PrepareStage`

- [ ] **Step 4: 写路径、状态、实体、仓库**

`DeployPaths.java`：

```java
package com.local.cicd.deploy;

import com.local.cicd.common.CicdProperties;
import java.nio.file.Path;
import org.springframework.stereotype.Component;

@Component
public class DeployPaths {

    private final CicdProperties properties;

    public DeployPaths(CicdProperties properties) {
        this.properties = properties;
    }

    public Path home() {
        return Path.of(properties.home()).toAbsolutePath().normalize();
    }

    /** 永久目录：构建区可删，这里不能删 */
    public Path deployDir(String slug) {
        return home().resolve("deploy").resolve(slug);
    }

    /** 一次性工作区，只用于重部署时回捞 compose */
    public Path workspaceDir(String slug, long buildNo) {
        return home().resolve("workspaces").resolve(slug).resolve(Long.toString(buildNo));
    }
}
```

`DeployStatus.java`：

```java
package com.local.cicd.deploy;

public enum DeployStatus {
    /** PREPARE 写完快照，等 DEPLOY */
    PREPARED,
    SUCCESS,
    WARNING,
    FAILED,
    SKIPPED
}
```

`DeployRecord.java`（表由 M3 建，实体归 M5）：

```java
package com.local.cicd.deploy;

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
@Table(name = "deploy_record")
@Getter
@Setter
@NoArgsConstructor
public class DeployRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long projectId;

    @Column(nullable = false)
    private Long buildId;

    @Column(length = 500)
    private String imageRef;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DeployStatus status;

    @Column(length = 2000)
    private String message;

    @Column(columnDefinition = "MEDIUMTEXT")
    private String configSnapshot;

    @Column(columnDefinition = "MEDIUMTEXT")
    private String composeSnapshot;

    @Column(nullable = false)
    private LocalDateTime createdAt;
}
```

`DeployRecordRepository.java`：

```java
package com.local.cicd.deploy;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeployRecordRepository extends JpaRepository<DeployRecord, Long> {

    List<DeployRecord> findByProjectIdOrderByIdDesc(Long projectId);

    Optional<DeployRecord> findTopByProjectIdAndBuildIdOrderByIdDesc(Long projectId, Long buildId);
}
```

`DeployRecordService.java`：

```java
package com.local.cicd.deploy;

import com.local.cicd.project.ProjectService;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeployRecordService {

    private static final int MESSAGE_LIMIT = 2000;

    private final DeployRecordRepository repository;
    private final ProjectService projectService;

    public DeployRecordService(DeployRecordRepository repository, ProjectService projectService) {
        this.repository = repository;
        this.projectService = projectService;
    }

    @Transactional
    public DeployRecord start(long projectId, long buildId, String imageRef,
                              String configSnapshot, String composeSnapshot) {
        DeployRecord record = new DeployRecord();
        record.setProjectId(projectId);
        record.setBuildId(buildId);
        record.setImageRef(imageRef);
        record.setStatus(DeployStatus.PREPARED);
        record.setConfigSnapshot(configSnapshot);
        record.setComposeSnapshot(composeSnapshot);
        record.setCreatedAt(LocalDateTime.now());
        return repository.save(record);
    }

    @Transactional
    public DeployRecord finish(long projectId, long buildId, String imageRef,
                               DeployStatus status, String message) {
        DeployRecord record = repository
            .findTopByProjectIdAndBuildIdOrderByIdDesc(projectId, buildId)
            .orElseGet(() -> {
                DeployRecord created = new DeployRecord();
                created.setProjectId(projectId);
                created.setBuildId(buildId);
                created.setImageRef(imageRef);
                created.setCreatedAt(LocalDateTime.now());
                return created;
            });
        record.setStatus(status);
        record.setMessage(message == null
            ? null
            : (message.length() > MESSAGE_LIMIT ? message.substring(0, MESSAGE_LIMIT) : message));
        return repository.save(record);
    }

    @Transactional(readOnly = true)
    public List<DeployRecord> list(long projectId) {
        projectService.get(projectId);
        return repository.findByProjectIdOrderByIdDesc(projectId);
    }
}
```

- [ ] **Step 5: 写 `DeployDirectoryWriter`**

```java
package com.local.cicd.deploy;

import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigOutputService;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.variable.RenderedVariable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 部署目录的完整内容：docker-compose.yml + DEPLOY 锚点配置输出 + .env。
 * 工作区在构建结束后会被删掉，所以这里写的是内容，不是引用。
 */
@Component
public class DeployDirectoryWriter {

    static final int SNAPSHOT_LIMIT = 60_000;

    private final DeployPaths paths;
    private final ConfigOutputService configOutputs;
    private final DeployConfigWriter configWriter;
    private final EnvFileWriter envWriter;

    public DeployDirectoryWriter(DeployPaths paths, ConfigOutputService configOutputs,
                                 DeployConfigWriter configWriter, EnvFileWriter envWriter) {
        this.paths = paths;
        this.configOutputs = configOutputs;
        this.configWriter = configWriter;
        this.envWriter = envWriter;
    }

    public Result write(Project project, ResolvedProjectSettings settings,
                        ComposeSource compose, ComposeSource composeMasked,
                        List<RenderedVariable> variables) {
        Path deployDir = paths.deployDir(settings.slug());
        try {
            Files.createDirectories(deployDir);
        } catch (IOException e) {
            throw new DeployException("无法创建部署目录: " + deployDir, e);
        }

        Path composeFile = deployDir.resolve(ComposeResolver.DEPLOY_FILE_NAME);
        DeployConfigWriter.writeText(composeFile, compose.content());

        List<DeployConfigWriter.WrittenFile> files = configWriter.write(deployDir,
            configOutputs.enabledFor(project.getId(), ConfigAnchor.DEPLOY), variables);
        EnvFileWriter.EnvFile env = envWriter.write(deployDir, variables, settings.envName());

        return new Result(deployDir, composeFile, compose.origin(),
            configSnapshot(env, files, variables),
            truncate(DeployConfigWriter.scrub(composeMasked.content(), variables)));
    }

    private static String configSnapshot(EnvFileWriter.EnvFile env,
                                         List<DeployConfigWriter.WrittenFile> files,
                                         List<RenderedVariable> variables) {
        StringBuilder sb = new StringBuilder();
        appendBlock(sb, EnvFileWriter.FILE_NAME, env.maskedContent());
        files.forEach(f -> appendBlock(sb, f.targetPath(), f.maskedContent()));
        return truncate(DeployConfigWriter.scrub(sb.toString(), variables));
    }

    private static void appendBlock(StringBuilder sb, String name, String content) {
        sb.append("### ").append(name.replace('\\', '/')).append('\n').append(content);
        if (!content.endsWith("\n")) {
            sb.append('\n');
        }
    }

    static String truncate(String text) {
        if (text == null || text.length() <= SNAPSHOT_LIMIT) {
            return text;
        }
        return text.substring(0, SNAPSHOT_LIMIT) + "\n…(truncated)";
    }

    public record Result(Path deployDir, Path composeFile, String composeOrigin,
                         String configSnapshot, String composeSnapshot) {
    }
}
```

- [ ] **Step 6: 写 `PrepareStage`**

```java
package com.local.cicd.deploy;

import com.local.cicd.build.BuildContext;
import com.local.cicd.build.Stage;
import com.local.cicd.build.StageResult;
import com.local.cicd.build.StageType;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.variable.RenderedVariable;
import com.local.cicd.variable.VariableService;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * S6：确保部署目录 → 写 compose → 写配置输出 → 写 .env → compose config -q → 写 deploy_record。
 * 校验放在写记录之前：语法错就不该留下一条"准备完成"的记录。
 */
@Component
public class PrepareStage implements Stage {

    private final VariableService variableService;
    private final ComposeResolver composeResolver;
    private final DeployDirectoryWriter directoryWriter;
    private final ComposeService composeService;
    private final DeployRecordService records;

    public PrepareStage(VariableService variableService, ComposeResolver composeResolver,
                        DeployDirectoryWriter directoryWriter, ComposeService composeService,
                        DeployRecordService records) {
        this.variableService = variableService;
        this.composeResolver = composeResolver;
        this.directoryWriter = directoryWriter;
        this.composeService = composeService;
        this.records = records;
    }

    @Override
    public StageType type() {
        return StageType.PREPARE;
    }

    @Override
    public StageResult run(BuildContext ctx) {
        Project project = ctx.getProject();
        ResolvedProjectSettings settings = ctx.getSettings();
        long projectId = project.getId();

        List<RenderedVariable> variables = variableService.loadForRender(projectId);
        List<RenderedVariable> masked = DeployConfigWriter.mask(variables);

        ComposeSource compose = composeResolver.resolve(project, ctx.getWorkspace(), variables);
        ComposeSource composeMasked = composeResolver.resolve(project, ctx.getWorkspace(), masked);

        DeployDirectoryWriter.Result result =
            directoryWriter.write(project, settings, compose, composeMasked, variables);
        ctx.setDeployDir(result.deployDir());
        ctx.getLog().line("部署目录: " + result.deployDir());
        ctx.getLog().line("compose 来源: " + result.composeOrigin()
            + " → " + result.composeFile().getFileName());

        CommandResult check = composeService.validate(
            result.deployDir(), settings.slug(), ctx.getLog()::line);
        if (!check.success()) {
            throw new DeployException("docker compose config 校验失败 (exit="
                + check.exitCode() + "): " + ComposeService.tail(check.output(), 1200));
        }

        records.start(projectId, ctx.getBuildId(), ctx.getImageRef(),
            result.configSnapshot(), result.composeSnapshot());

        return StageResult.ok("配置与 compose 已就绪: " + result.deployDir());
    }
}
```

- [ ] **Step 7: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=PrepareStageIT`
Expected: PASS（4 个用例）

- [ ] **Step 8: Commit**

```bash
git add backend/src/main/java/com/local/cicd/deploy backend/src/test/java/com/local/cicd/deploy/PrepareStageIT.java backend/src/test/java/com/local/cicd/support
git commit -m "feat: 部署目录写入与 PREPARE 阶段"
```

### Task 6: `DeployStage`（启动与健康快照）

**Files:**
- Create: `backend/src/main/java/com/local/cicd/deploy/DeployStage.java`
- Test: `backend/src/test/java/com/local/cicd/deploy/DeployStageIT.java`

**Interfaces:**
- Consumes: `Stage` / `StageType.DEPLOY` / `StageResult` / `BuildContext`（M3）、`ComposeService`、`DeployRecordService`、`ResolvedProjectSettings.deployEnabled()/slug()`
- Produces:
  - `DeployStage(ComposeService, DeployRecordService)`：等待 10 秒
  - `DeployStage(ComposeService, DeployRecordService, Duration settleDelay)`：测试用 `Duration.ZERO`
  - `type() == StageType.DEPLOY`

行为（对齐设计稿 S7）：

| 情况 | 阶段结果 | 记录 |
|---|---|---|
| `deploy_enabled=false` | `SKIPPED`，docker 一次都不调用 | `SKIPPED` |
| `compose up` 非零退出 | 抛 `DeployException`（`exit=N`） | `FAILED` |
| 全部容器 `running` | `SUCCESS` | `SUCCESS` |
| 有非 `running` 容器 | `WARNING`，消息含容器名与退出码 | `WARNING` |
| `compose ps` 本身失败 | `WARNING`（容器已启动，不回滚） | `WARNING` |
| `compose ps` 一个容器都没有 | `WARNING` | `WARNING` |

**绝不自动回滚**：失败只留现场（部署目录 + 记录 + 日志），由人决定重部署哪个历史镜像。

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.local.cicd.build.BuildContext;
import com.local.cicd.build.EffectiveSettingsFactory;
import com.local.cicd.build.StageResult;
import com.local.cicd.build.StageStatus;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.support.BuildFixture;
import com.local.cicd.support.DockerStub;
import com.local.cicd.support.RecordingBuildLog;
import com.local.cicd.support.TestCicdProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class DeployStageIT extends AbstractIntegrationTest {

    @Autowired
    ProjectService projectService;

    @Autowired
    DeployRecordRepository deployRecordRepository;

    @Autowired
    JdbcTemplate jdbc;

    @TempDir
    Path home;

    private DeployStage stage(DockerStub stub) {
        return new DeployStage(
            new ComposeService(
                new ProcessCommandRunner(),
                new CommandResolver(new ToolProperties(null, null, stub.executable())),
                new ObjectMapper()),
            new DeployRecordService(deployRecordRepository, projectService),
            Duration.ZERO);
    }

    private Project createProject(String name, boolean deployEnabled) {
        return projectService.create(new ProjectRequest(
            name, "https://example.com/demo.git", null, "main", null, null, null,
            false, null, null, null, null, null,
            ComposeMode.REPO, null, null, deployEnabled, null));
    }

    private BuildContext context(Project project, long buildId, Path deployDir) throws IOException {
        ResolvedProjectSettings settings = new ProjectSettingsResolver().resolve(project, null);
        Files.createDirectories(deployDir);
        Files.writeString(deployDir.resolve("docker-compose.yml"), "services:\n  web:\n    image: demo:1\n");
        BuildContext ctx = new BuildContext(buildId, 1L, project, settings,
            new EffectiveSettingsFactory(TestCicdProperties.of(home)).create(settings),
            "main", "0".repeat(40), new RecordingBuildLog(home));
        ctx.setDeployDir(deployDir);
        ctx.setImageRef("demo:1");
        return ctx;
    }

    private DeployRecord only(long projectId) {
        List<DeployRecord> records = deployRecordRepository.findByProjectIdOrderByIdDesc(projectId);
        assertThat(records).hasSize(1);
        return records.get(0);
    }

    @Test
    void skipsWhenDeployDisabledAndNeverCallsDocker() throws Exception {
        Project project = createProject("Deploy Off", false);
        long buildId = BuildFixture.insert(jdbc, project.getId(), 1L, "deploy-off:1");
        DockerStub stub = DockerStub.ok(home.resolve("bin-off"));
        BuildContext ctx = context(project, buildId, home.resolve("deploy/deploy-off"));

        StageResult result = stage(stub).run(ctx);

        assertThat(result.status()).isEqualTo(StageStatus.SKIPPED);
        assertThat(stub.calls()).isEmpty();
        assertThat(only(project.getId()).getStatus()).isEqualTo(DeployStatus.SKIPPED);
    }

    @Test
    void reportsSuccessWhenAllContainersAreRunning() throws Exception {
        Project project = createProject("Deploy Good", true);
        long buildId = BuildFixture.insert(jdbc, project.getId(), 2L, "deploy-good:1");
        DockerStub stub = DockerStub.ok(home.resolve("bin-good"),
            """
            {"Name":"deploy-good-web-1","Service":"web","State":"running"}""");
        BuildContext ctx = context(project, buildId, home.resolve("deploy/deploy-good"));

        StageResult result = stage(stub).run(ctx);

        assertThat(result.status()).isEqualTo(StageStatus.SUCCESS);
        assertThat(stub.args()).containsExactly(
            "compose -p deploy-good up -d --remove-orphans",
            "compose -p deploy-good ps --format json");
        DeployRecord record = only(project.getId());
        assertThat(record.getStatus()).isEqualTo(DeployStatus.SUCCESS);
        assertThat(record.getMessage()).contains("1 个容器");
    }

    @Test
    void warnsAndRecordsContainerNamesWhenAContainerIsNotRunning() throws Exception {
        Project project = createProject("Deploy Warn", true);
        long buildId = BuildFixture.insert(jdbc, project.getId(), 3L, "deploy-warn:1");
        DockerStub stub = DockerStub.ok(home.resolve("bin-warn"),
            """
            {"Name":"deploy-warn-web-1","Service":"web","State":"running"}""",
            """
            {"Name":"deploy-warn-db-1","Service":"db","State":"exited","ExitCode":137}""");
        BuildContext ctx = context(project, buildId, home.resolve("deploy/deploy-warn"));

        StageResult result = stage(stub).run(ctx);

        assertThat(result.status()).isEqualTo(StageStatus.WARNING);
        assertThat(result.message()).contains("deploy-warn-db-1").contains("exit=137");
        DeployRecord record = only(project.getId());
        assertThat(record.getStatus()).isEqualTo(DeployStatus.WARNING);
        assertThat(record.getMessage()).contains("deploy-warn-db-1");
    }

    @Test
    void failsAndRecordsFailureWhenComposeUpFails() throws Exception {
        Project project = createProject("Deploy Bad", true);
        long buildId = BuildFixture.insert(jdbc, project.getId(), 4L, "deploy-bad:1");
        DockerStub stub = DockerStub.create(home.resolve("bin-bad"), 4, List.of());
        BuildContext ctx = context(project, buildId, home.resolve("deploy/deploy-bad"));

        assertThatThrownBy(() -> stage(stub).run(ctx))
            .isInstanceOf(DeployException.class)
            .hasMessageContaining("exit=4");

        assertThat(only(project.getId()).getStatus()).isEqualTo(DeployStatus.FAILED);
    }

    @Test
    void warnsWhenPsCannotBeRead() throws Exception {
        Project project = createProject("Deploy PsFail", true);
        long buildId = BuildFixture.insert(jdbc, project.getId(), 5L, "deploy-psfail:1");
        DockerStub upOkButPsFails = DockerStub.create(home.resolve("bin-ps"), 0, List.of());
        BuildContext ctx = context(project, buildId, home.resolve("deploy/deploy-psfail"));

        // stub 对 up 与 ps 返回同一个退出码，这里用 0；再用一个只会失败的 ComposeService 验证告警分支
        DeployStage stage = new DeployStage(new ComposeService(
            new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, upOkButPsFails.executable())),
            new ObjectMapper()) {
            @Override
            public List<ComposeContainer> ps(Path deployDir, String slug, com.local.cicd.exec.OutputSink sink) {
                throw new DeployException("docker compose ps 失败 (exit=1): boom");
            }
        }, new DeployRecordService(deployRecordRepository, projectService), Duration.ZERO);

        StageResult result = stage.run(ctx);

        assertThat(result.status()).isEqualTo(StageStatus.WARNING);
        assertThat(result.message()).contains("无法读取容器状态");
        assertThat(only(project.getId()).getStatus()).isEqualTo(DeployStatus.WARNING);
    }

    @Test
    void warnsWhenPsReturnsNoContainer() throws Exception {
        Project project = createProject("Deploy Empty", true);
        long buildId = BuildFixture.insert(jdbc, project.getId(), 6L, "deploy-empty:1");
        DockerStub stub = DockerStub.ok(home.resolve("bin-empty"));
        BuildContext ctx = context(project, buildId, home.resolve("deploy/deploy-empty"));

        StageResult result = stage(stub).run(ctx);

        assertThat(result.status()).isEqualTo(StageStatus.WARNING);
        assertThat(result.message()).contains("未返回任何容器");
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=DeployStageIT`
Expected: 编译失败，找不到 `DeployStage`

- [ ] **Step 3: 写实现**

```java
package com.local.cicd.deploy;

import com.local.cicd.build.BuildContext;
import com.local.cicd.build.Stage;
import com.local.cicd.build.StageResult;
import com.local.cicd.build.StageType;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.project.ResolvedProjectSettings;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * S7：compose up -d --remove-orphans，等 10 秒看容器状态。
 * 有容器没起来只报 WARNING 并记录容器名，绝不自动回滚。
 */
@Component
public class DeployStage implements Stage {

    static final Duration DEFAULT_SETTLE_DELAY = Duration.ofSeconds(10);

    private final ComposeService composeService;
    private final DeployRecordService records;
    private final Duration settleDelay;

    public DeployStage(ComposeService composeService, DeployRecordService records) {
        this(composeService, records, DEFAULT_SETTLE_DELAY);
    }

    public DeployStage(ComposeService composeService, DeployRecordService records,
                       Duration settleDelay) {
        this.composeService = composeService;
        this.records = records;
        this.settleDelay = settleDelay;
    }

    @Override
    public StageType type() {
        return StageType.DEPLOY;
    }

    @Override
    public StageResult run(BuildContext ctx) {
        ResolvedProjectSettings settings = ctx.getSettings();
        long projectId = ctx.getProject().getId();

        if (!settings.deployEnabled()) {
            return finish(ctx, DeployStatus.SKIPPED, StageResult.skipped(
                "deploy_enabled=false，跳过容器启动"));
        }

        Path deployDir = ctx.getDeployDir();
        if (deployDir == null || !Files.isDirectory(deployDir)) {
            throw new DeployException("部署目录不存在，PREPARE 阶段未成功");
        }

        CommandResult up = composeService.up(deployDir, settings.slug(), ctx.getLog()::line);
        if (!up.success()) {
            String message = "docker compose up 失败 (exit=" + up.exitCode() + "): "
                + ComposeService.tail(up.output(), 1200);
            records.finish(projectId, ctx.getBuildId(), ctx.getImageRef(),
                DeployStatus.FAILED, message);
            throw new DeployException(message);
        }

        sleep(settleDelay);

        List<ComposeContainer> containers;
        try {
            containers = composeService.ps(deployDir, settings.slug(), ctx.getLog()::line);
        } catch (DeployException e) {
            return finish(ctx, DeployStatus.WARNING,
                StageResult.warning("容器已启动，但无法读取容器状态: " + e.getMessage()));
        }

        if (containers.isEmpty()) {
            return finish(ctx, DeployStatus.WARNING,
                StageResult.warning("compose ps 未返回任何容器，请检查 compose 服务定义"));
        }

        List<ComposeContainer> unhealthy = containers.stream()
            .filter(container -> !container.running())
            .toList();
        if (!unhealthy.isEmpty()) {
            String names = unhealthy.stream()
                .map(ComposeContainer::describe)
                .collect(Collectors.joining(", "));
            return finish(ctx, DeployStatus.WARNING,
                StageResult.warning("容器未运行: " + names));
        }

        return finish(ctx, DeployStatus.SUCCESS,
            StageResult.ok("已启动 " + containers.size() + " 个容器"));
    }

    private StageResult finish(BuildContext ctx, DeployStatus status, StageResult result) {
        records.finish(ctx.getProject().getId(), ctx.getBuildId(), ctx.getImageRef(),
            status, result.message());
        return result;
    }

    private static void sleep(Duration delay) {
        if (delay == null || delay.isZero() || delay.isNegative()) {
            return;
        }
        try {
            Thread.sleep(delay.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DeployException("等待容器状态时被中断");
        }
    }
}
```

- [ ] **Step 4: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=DeployStageIT`
Expected: PASS（6 个用例）

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/local/cicd/deploy/DeployStage.java backend/src/test/java/com/local/cicd/deploy/DeployStageIT.java
git commit -m "feat: DEPLOY 阶段启动容器与状态快照"
```

---

### Task 7: 部署记录接口与历史镜像重部署

**Files:**
- Create: `backend/src/main/java/com/local/cicd/deploy/BuildImageLookup.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/JdbcBuildImageLookup.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/RedeployService.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/DeployController.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/dto/DeployRecordResponse.java`
- Create: `backend/src/main/java/com/local/cicd/deploy/dto/RedeployRequest.java`
- Test: `backend/src/test/java/com/local/cicd/deploy/DeployControllerIT.java`

**Interfaces:**
- Consumes: `DeployRecordService`、`DeployPaths`、`ComposeResolver`、`DeployDirectoryWriter`、`ComposeService`、`ProjectSettingsResolver`、`RegistryRepository`、`VariableService`
- Produces:
  - `BuildImageLookup.find(long buildId) : Optional<BuildImage>`，`BuildImage(long buildId, long projectId, long buildNo, String imageRef)`
  - `RedeployService.redeploy(long projectId, long buildId) : DeployRecord`
  - `GET /api/projects/{projectId}/deploys → List<DeployRecordResponse>`
  - `POST /api/projects/{projectId}/deploys {buildId} → 202 DeployRecordResponse`
  - `DeployRecordResponse(Long id, Long projectId, Long buildId, String imageRef, DeployStatus status, String message, boolean hasSnapshots, LocalDateTime createdAt)`

三个决策先写清楚：

1. **重部署不复用构建流水线**：只重写部署目录（compose + 配置 + `.env`）再 `compose up`，不产生新 `build`、不产生新 tag、不重新构建镜像。这正是「改配置重启即可生效，无需重建镜像」。
2. **重部署同步执行**：单次最长 10 分钟（`compose up` 超时兜底），期间 HTTP 请求等待，返回 `202` 且 body 是最终记录。MVP 的人工操作频率低，不为此再引入第二套异步执行器；若将来前置代理超时，把 `redeploy` 交给 `BuildExecutor` 即可，接口不变。
3. **`composeMode=REPO` 且工作区已被清理时**，优先复用部署目录里已有的 `docker-compose.yml`（那是上次真正部署过的版本）；部署目录也没有才去历史工作区捞；都没有就报错要求先跑一次完整构建。

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.support.BuildFixture;
import com.local.cicd.support.DockerStub;
import com.local.cicd.variable.VariableService;
import com.local.cicd.variable.dto.VariableRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

class DeployControllerIT extends AbstractIntegrationTest {

    private static final Path HOME = tempDir();
    private static final DockerStub STUB = DockerStub.ok(HOME.resolve("bin"));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("cicd.home", HOME::toString);
        registry.add("cicd.tools.docker", STUB::executable);
    }

    private static Path tempDir() {
        try {
            return Files.createTempDirectory("cicd-m5-");
        } catch (IOException e) {
            throw new IllegalStateException("无法创建测试目录", e);
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ProjectService projectService;

    @Autowired
    VariableService variableService;

    @Autowired
    DeployRecordRepository deployRecordRepository;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void resetStub() throws IOException {
        Files.deleteIfExists(STUB.argvLog());
    }

    private Project createProject(String name) {
        return projectService.create(new ProjectRequest(
            name, "https://example.com/demo.git", null, "main", null, null, null,
            false, null, null, null, null, null,
            ComposeMode.OVERRIDE, "services:\n  web:\n    image: ${IMAGE_REF}\n", null, true, null));
    }

    @Test
    void redeploysHistoricalImageAndWritesMaskedRecord() throws Exception {
        Project project = createProject("Redeploy Demo");
        variableService.upsert(project.getId(),
            new VariableRequest("spring.datasource.password", "db-pass", true, null));
        long buildId = BuildFixture.insert(jdbc, project.getId(), 7L, "demo:v1.0.0-000101-07");

        mvc.perform(post("/api/projects/" + project.getId() + "/deploys")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"buildId\":" + buildId + "}"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.buildId").value(buildId))
            .andExpect(jsonPath("$.imageRef").value("demo:v1.0.0-000101-07"))
            .andExpect(jsonPath("$.status").value("SUCCESS"));

        Path deployDir = HOME.resolve("deploy").resolve(project.getSlug());
        assertThat(Files.readString(deployDir.resolve("docker-compose.yml")))
            .contains("image: ${IMAGE_REF}");
        assertThat(Files.readString(deployDir.resolve(".env")))
            .contains("SPRING_PROFILES_ACTIVE=prod")
            .contains("SPRING_DATASOURCE_PASSWORD=db-pass");
        assertThat(STUB.args()).containsExactly(
            "compose -p " + project.getSlug() + " config -q",
            "compose -p " + project.getSlug() + " up -d --remove-orphans");

        DeployRecord record = deployRecordRepository
            .findByProjectIdOrderByIdDesc(project.getId()).get(0);
        assertThat(record.getStatus()).isEqualTo(DeployStatus.SUCCESS);
        assertThat(record.getConfigSnapshot()).contains("********").doesNotContain("db-pass");

        mvc.perform(get("/api/projects/" + project.getId() + "/deploys"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].imageRef").value("demo:v1.0.0-000101-07"))
            .andExpect(jsonPath("$[0].hasSnapshots").value(true))
            .andExpect(jsonPath("$[0].configSnapshot").doesNotExist());
    }

    @Test
    void rejectsUnknownBuild() throws Exception {
        Project project = createProject("Redeploy Unknown");

        mvc.perform(post("/api/projects/" + project.getId() + "/deploys")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"buildId\":999999}"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("BUILD_NOT_FOUND"));

        assertThat(STUB.calls()).isEmpty();
    }

    @Test
    void rejectsBuildWithoutImage() throws Exception {
        Project project = createProject("Redeploy NoImage");
        long buildId = BuildFixture.insert(jdbc, project.getId(), 8L, null);

        mvc.perform(post("/api/projects/" + project.getId() + "/deploys")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"buildId\":" + buildId + "}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("PREFLIGHT_FAILED"));

        assertThat(STUB.calls()).isEmpty();
    }

    @Test
    void rejectsBuildOfAnotherProject() throws Exception {
        Project owner = createProject("Redeploy Owner");
        Project other = createProject("Redeploy Other");
        long buildId = BuildFixture.insert(jdbc, owner.getId(), 9L, "owner:1");

        mvc.perform(post("/api/projects/" + other.getId() + "/deploys")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"buildId\":" + buildId + "}"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("BUILD_NOT_FOUND"));
    }

    @Test
    void listsDeploysOnlyForExistingProject() throws Exception {
        mvc.perform(get("/api/projects/999999/deploys"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("PROJECT_NOT_FOUND"));
    }

    @Test
    void returnsEmptyListForProjectWithoutDeploys() throws Exception {
        Project project = createProject("Redeploy Empty");

        mvc.perform(get("/api/projects/" + project.getId() + "/deploys"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=DeployControllerIT`
Expected: 404 / 编译失败

- [ ] **Step 3: 写查询接口与实现**

`BuildImageLookup.java`：

```java
package com.local.cicd.deploy;

import java.util.Optional;

/**
 * 重部署只需要 build 的四个字段，用窄接口而不是整个 Build 实体，
 * 避免 M5 反向依赖 M3 的实体细节。
 */
public interface BuildImageLookup {

    Optional<BuildImage> find(long buildId);

    record BuildImage(long buildId, long projectId, long buildNo, String imageRef) {
    }
}
```

`JdbcBuildImageLookup.java`：

```java
package com.local.cicd.deploy;

import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class JdbcBuildImageLookup implements BuildImageLookup {

    private final JdbcTemplate jdbc;

    public JdbcBuildImageLookup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<BuildImage> find(long buildId) {
        return jdbc.query(
            "select id, project_id, build_no, image_ref from build where id = ?",
            rs -> rs.next()
                ? Optional.of(new BuildImage(
                    rs.getLong("id"),
                    rs.getLong("project_id"),
                    rs.getLong("build_no"),
                    rs.getString("image_ref")))
                : Optional.empty(),
            buildId);
    }
}
```

- [ ] **Step 4: 写重部署服务**

```java
package com.local.cicd.deploy;

import com.local.cicd.common.ApiException;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.registry.RegistryView;
import com.local.cicd.variable.RenderedVariable;
import com.local.cicd.variable.VariableService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 用历史镜像重部署：重写部署目录，compose config -q，再 up。不产生新 build / 新 tag。
 */
@Service
public class RedeployService {

    private final ProjectService projectService;
    private final ProjectSettingsResolver settingsResolver;
    private final RegistryRepository registryRepository;
    private final VariableService variableService;
    private final BuildImageLookup buildLookup;
    private final DeployPaths paths;
    private final ComposeResolver composeResolver;
    private final DeployDirectoryWriter directoryWriter;
    private final ComposeService composeService;
    private final DeployRecordService records;

    public RedeployService(ProjectService projectService,
                           ProjectSettingsResolver settingsResolver,
                           RegistryRepository registryRepository,
                           VariableService variableService,
                           BuildImageLookup buildLookup,
                           DeployPaths paths,
                           ComposeResolver composeResolver,
                           DeployDirectoryWriter directoryWriter,
                           ComposeService composeService,
                           DeployRecordService records) {
        this.projectService = projectService;
        this.settingsResolver = settingsResolver;
        this.registryRepository = registryRepository;
        this.variableService = variableService;
        this.buildLookup = buildLookup;
        this.paths = paths;
        this.composeResolver = composeResolver;
        this.directoryWriter = directoryWriter;
        this.composeService = composeService;
        this.records = records;
    }

    public DeployRecord redeploy(long projectId, long buildId) {
        Project project = projectService.get(projectId);
        BuildImageLookup.BuildImage build = buildLookup.find(buildId)
            .filter(candidate -> candidate.projectId() == projectId)
            .orElseThrow(() -> ApiException.notFound("BUILD_NOT_FOUND",
                "构建不存在: " + buildId));
        if (build.imageRef() == null || build.imageRef().isBlank()) {
            throw ApiException.conflict("PREFLIGHT_FAILED",
                "构建 #" + build.buildNo() + " 没有镜像，无法重部署");
        }

        ResolvedProjectSettings settings = settingsResolver.resolve(project, registryView(project));
        Path workspace = paths.workspaceDir(settings.slug(), build.buildNo());
        List<RenderedVariable> variables = variableService.loadForRender(projectId);
        List<RenderedVariable> masked = DeployConfigWriter.mask(variables);

        DeployDirectoryWriter.Result files = directoryWriter.write(project, settings,
            composeFor(project, workspace, variables),
            composeFor(project, workspace, masked),
            variables);

        DeployRecord record = records.start(projectId, buildId, build.imageRef(),
            files.configSnapshot(), files.composeSnapshot());

        CommandResult check = composeService.validate(files.deployDir(), settings.slug(), line -> { });
        if (!check.success()) {
            return records.finish(projectId, buildId, build.imageRef(), DeployStatus.FAILED,
                "compose config 校验失败 (exit=" + check.exitCode() + "): "
                    + ComposeService.tail(check.output(), 1200));
        }

        CommandResult up = composeService.up(files.deployDir(), settings.slug(), line -> { });
        if (!up.success()) {
            return records.finish(projectId, buildId, build.imageRef(), DeployStatus.FAILED,
                "compose up 失败 (exit=" + up.exitCode() + "): "
                    + ComposeService.tail(up.output(), 1200));
        }
        return records.finish(projectId, buildId, build.imageRef(), DeployStatus.SUCCESS,
            "已用历史镜像 " + build.imageRef() + " 重新部署");
    }

    private ComposeSource composeFor(Project project, Path workspace,
                                     List<RenderedVariable> variables) {
        if (project.getComposeMode() == ComposeMode.OVERRIDE) {
            return composeResolver.resolve(project, workspace, variables);
        }
        Path deployed = paths.deployDir(project.getSlug()).resolve(ComposeResolver.DEPLOY_FILE_NAME);
        if (Files.isRegularFile(deployed)) {
            return new ComposeSource("deploy/" + ComposeResolver.DEPLOY_FILE_NAME,
                read(deployed), false);
        }
        if (workspace != null && Files.isDirectory(workspace)) {
            return composeResolver.resolve(project, workspace, variables);
        }
        throw ApiException.conflict("PREFLIGHT_FAILED",
            "部署目录与工作区都没有 compose 文件，请先跑一次完整构建");
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new DeployException("读取部署目录的 compose 失败: " + file, e);
        }
    }

    private RegistryView registryView(Project project) {
        if (project.getRegistryId() == null) {
            return null;
        }
        return registryRepository.findById(project.getRegistryId())
            .map(r -> new RegistryView(r.getHost(), r.getNamespace()))
            .orElse(null);
    }
}
```

- [ ] **Step 5: 写 DTO 与控制器**

`dto/RedeployRequest.java`：

```java
package com.local.cicd.deploy.dto;

import jakarta.validation.constraints.NotNull;

public record RedeployRequest(@NotNull Long buildId) {
}
```

`dto/DeployRecordResponse.java`（快照正文不进列表响应，只给是否有）：

```java
package com.local.cicd.deploy.dto;

import com.local.cicd.deploy.DeployRecord;
import com.local.cicd.deploy.DeployStatus;
import java.time.LocalDateTime;

public record DeployRecordResponse(
    Long id,
    Long projectId,
    Long buildId,
    String imageRef,
    DeployStatus status,
    String message,
    boolean hasSnapshots,
    LocalDateTime createdAt
) {
    public static DeployRecordResponse from(DeployRecord record) {
        return new DeployRecordResponse(
            record.getId(), record.getProjectId(), record.getBuildId(), record.getImageRef(),
            record.getStatus(), record.getMessage(),
            record.getConfigSnapshot() != null || record.getComposeSnapshot() != null,
            record.getCreatedAt());
    }
}
```

`DeployController.java`：

```java
package com.local.cicd.deploy;

import com.local.cicd.deploy.dto.DeployRecordResponse;
import com.local.cicd.deploy.dto.RedeployRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/deploys")
public class DeployController {

    private final DeployRecordService records;
    private final RedeployService redeployService;

    public DeployController(DeployRecordService records, RedeployService redeployService) {
        this.records = records;
        this.redeployService = redeployService;
    }

    @GetMapping
    public List<DeployRecordResponse> list(@PathVariable long projectId) {
        return records.list(projectId).stream().map(DeployRecordResponse::from).toList();
    }

    @PostMapping
    public ResponseEntity<DeployRecordResponse> redeploy(
            @PathVariable long projectId,
            @Valid @RequestBody RedeployRequest request) {
        DeployRecord record = redeployService.redeploy(projectId, request.buildId());
        return ResponseEntity.accepted().body(DeployRecordResponse.from(record));
    }
}
```

- [ ] **Step 6: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=DeployControllerIT`
Expected: PASS（6 个用例）。`@DynamicPropertySource` 把 `cicd.home` 与 `cicd.tools.docker` 指向临时目录，所以整个用例里没有一次真实 docker 调用。

- [ ] **Step 7: 全量回归**

Run: `cd backend && ./mvnw -q test`
Expected: 全部 PASS。特别确认 M1 的 `CustomTemplateRendererTest`、`PreviewControllerIT` 与 M2 的 `ReleaseTagWorkflowIT` 没被影响。

- [ ] **Step 8: Commit**

```bash
git add backend/src/main/java/com/local/cicd/deploy backend/src/test/java/com/local/cicd/deploy/DeployControllerIT.java
git commit -m "feat: 部署记录接口与历史镜像重部署"
```

---

## 验收清单

- [ ] compose 查找顺序为 `docker-compose.yml` → `compose.yml` → `docker-compose.yaml`；都找不到时阶段失败，消息里列出三个候选
- [ ] `composeMode=OVERRIDE` 时 `{{key}}` 被变量值替换，`${KEY}` 原样保留（由 compose + `.env` 负责）
- [ ] 项目设置里显式填了 `compose_path` 时优先用它，且路径不得越出工作区
- [ ] `anchor=DEPLOY` 的配置输出落在 `{CICD_HOME}/deploy/{slug}/` 下，`../` 越界被拒（`INVALID_PATH`）
- [ ] 生成的配置文件里敏感变量是**真实值**；日志、快照、预览里是 `********`
- [ ] `.env` 一定包含 `SPRING_PROFILES_ACTIVE={envName}`（默认 `prod`）
- [ ] 已存在的 `.env` 里未被变量表覆盖的键与注释被保留，同键被变量表覆盖而不是整文件重写
- [ ] `docker compose -p {slug} config -q` 失败时 PREPARE 失败，且**不会**执行 `compose up`，也不留部署记录
- [ ] `deploy_enabled=false` 时 DEPLOY 返回 `SKIPPED`，`docker` 一次都不会被调用
- [ ] `compose up` 超时上限 10 分钟，失败记录 `FAILED` 并把 stderr 尾部带进消息
- [ ] 启动后等待 10 秒再 `compose ps --format json`；存在非 `running` 容器时返回 `WARNING` 且消息含容器名与退出码
- [ ] 部署失败**不自动回滚**，部署目录保持现状可供排查
- [ ] 部署目录在构建工作区被删掉后仍能独立 `docker compose up`（compose + `.env` + `config/` 都在里面）
- [ ] 重部署历史镜像只重写部署目录并 `compose up`，不产生新 `build`、不产生新 tag
- [ ] `GET /api/projects/{id}/deploys` 返回该项目的部署记录，未知项目 404
- [ ] 未知 `buildId` 或被别的项目引用时 404 `BUILD_NOT_FOUND`；`image_ref` 为空时 409 `PREFLIGHT_FAILED`
- [ ] 全量测试通过，且测试中没有一次真实 `docker` 调用（断言 stub 记录即可证明）

## 本阶段的范围裁剪

- **不做远程服务器部署**：只在 CI 所在机器上对本机 Docker 执行 compose。远程目标是整套 SSH/agent 方案，不属于 MVP。
- **不做滚动升级/蓝绿/健康检查等待**：只等 10 秒后取一次 `compose ps` 快照。compose 自己的 `healthcheck` 与 `depends_on` 语义交给 compose，平台不解释。
- **不做自动回滚**：失败保留现场（部署目录、`deploy_record`、构建日志），由人决定重部署哪个历史镜像。这是设计稿 §15 第 9 条。
- **不做 `compose down` / 镜像清理**：orphan 清理只靠 `--remove-orphans`；旧镜像与旧部署记录的清理归 M6 的保留策略。
- **不解析 compose 语义**：只做 `config -q` 语法校验，不校验 services / profiles / 端口冲突；也不做「AI 生成 compose」。
- **不做多环境编排**：`env_name` 只有一个约定值 `prod`，`.env` 只服务 compose 变量替换；要把变量注入容器环境，请在 compose 里写 `environment:` 引用 `${KEY}`（或自行 `env_file:` 指向 `config/` 下的文件）。
- **`.env` 由平台统一生成**：若同时存在 `targetPath=.env` 的 DEPLOY 配置输出，它先落盘、再由变量表合并覆盖，最终内容等价于「变量表 + 手写键」，不会出现两份互相打架的 `.env`。
- **重部署同步执行**：最长受 `compose up` 的 10 分钟超时约束，不引入第二套异步执行器。
- **compose 只是被复制**：REPO 模式下 compose 里若引用了仓库内其它相对路径文件（`configs:`、`build.context` 等），平台不会一并搬运；这类文件需要通过 `anchor=DEPLOY` 的配置输出显式落到部署目录。

## 对共享契约的遵守说明

- 阶段枚举、`Stage` 接口、`StageResult` 工厂、`BuildContext` 字段与 setter、`BuildLog` 方法、REST 路径与状态码、`deploy_record` 归属全部沿用 `_shared-contract.md`，没有改名、没有改签名、没有新增表
- 未新增错误码：`PROJECT_NOT_FOUND`（未知项目）、`BUILD_NOT_FOUND`（未知或不属于该项目的构建）、`PREFLIGHT_FAILED`（409，构建没有镜像 / 部署目录与工作区都没有 compose）、`INVALID_PATH`（路径越界）全部复用既有定义
- 未改 `CicdProperties` 与 `ToolProperties` 的构造，只读 `home()` 与 `tools.docker`
- 对 M1 的唯一改动是**抽出** `PlaceholderTemplate` 并把 `CustomTemplateRenderer` 改成委托：公开签名与输出行为不变，M1 的 3 个渲染器用例是回归证据


