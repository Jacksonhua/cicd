# 跨计划共享契约（M3–M7）

本文件是 M3–M7 实施计划的**唯一接口真相**。各计划不得自行改名或改签名；确需变更时，先在此文件登记，再写进计划。

## 1. 构建状态机

```java
public enum BuildStatus { QUEUED, RUNNING, SUCCESS, FAILED, CANCELLED, INTERRUPTED }

public enum StageStatus { PENDING, RUNNING, SUCCESS, FAILED, SKIPPED, WARNING, CANCELLED }

// 枚举顺序即执行顺序。版本号在 BUILD 末尾分配（镜像 tag 需要它），
// git tag 在 IMAGE/PUSH 成功后创建，因此 TAG 位于 PUSH 之后。
public enum StageType { CLONE, BUILD, IMAGE, PUSH, TAG, PREPARE, DEPLOY }
```

规则：

- 构建启动时一次性写入 7 条 `build_stage`，全部 `PENDING`
- 阶段返回 `FAILED` → 当前阶段 FAILED，其余保持 `PENDING` 并在构建结束时标 `SKIPPED`
- 阶段返回 `WARNING` → 构建继续（目前只有 TAG 的"推送失败"用）
- **版本号在 BUILD 末尾分配**：jar 确认产出后，按 `(项目, pom 版本, 当天)` 取下一个序号并写入 `ctx.tag`。分配后即使后续阶段失败也不回滚，**允许序号出现空档**。
- **TAG 只在产物链路成功后创建**：`IMAGE` 失败或 `PUSH` 失败 → 流水线停止，不创建 git tag；`IMAGE`/`PUSH` 被关闭（未配置 Docker/registry）时，TAG 紧随 BUILD 运行。tag 创建失败 = `FAILED`；tag 推送失败 = `WARNING`。
- 取消 → 当前阶段 `CANCELLED`，构建 `CANCELLED`
- 应用重启 → `RUNNING` 的构建置 `INTERRUPTED`；`current_stage` 保留真实阶段名，运行中的那条 `build_stage` 记 `FAILED` + 消息 `INTERRUPTED: 应用重启`，`error_stage` 写该阶段。**不要**把字符串 `INTERRUPTED` 写进 `current_stage`（它不是 `StageType`）。

## 2. 阶段接口与上下文

包名固定（M4–M7 计划里的 import 以此为准）：

| 包 | 内容 |
|---|---|
| `com.local.cicd.build` | `Build`、`BuildService`、`BuildStatus`、`StageType`、`StageStatus`、`TriggerType` |
| `com.local.cicd.build.log` | `BuildLog`、日志读写 |
| `com.local.cicd.pipeline` | `BuildContext`、`Stage`、`StageResult`、`BuildPipeline` |
| `com.local.cicd.pipeline.stage` | `CloneStage`、`MavenBuildStage`、`TagAllocator`、`TagStage` 及 M4/M5 的阶段实现 |
| `com.local.cicd.exec` / `git` / `docker` / `config` / `project` / `variable` / `registry` | 各自领域 |

```java
public interface Stage {
    StageType type();
    StageResult run(BuildContext ctx) throws Exception;
}

public record StageResult(StageStatus status, String message) {
    public static StageResult ok();
    public static StageResult ok(String message);
    public static StageResult warning(String message);
    public static StageResult skipped(String message);
}
```

`BuildContext` 是可变对象，阶段之间通过它传递产物；**不要**用静态变量或数据库字段传中间结果。

```java
public class BuildContext {
    private final long buildId;
    private final long buildNo;
    private final Project project;
    private final ResolvedProjectSettings settings;
    private final EffectiveSettings effective;   // 全局配置 + 项目设置合成（含 tagZone/home/并发与保留策略）
    private final String triggerBranch;
    private final String triggerCommit;
    private final BuildLog log;

    private Path workspace;      // CLONE 写入
    private String pomVersion;   // CLONE 写入
    private String commitSha;    // CLONE 写入
    private String commitSubject;// CLONE 写入
    private String jarPath;      // BUILD 写入（相对 workspace）
    private String tag;          // BUILD 末尾分配（TAG 只负责创建 git tag）
    private String imageRef;     // IMAGE 写入
    private Path deployDir;      // PREPARE 写入

    private final Map<String, String> attributes = new HashMap<>();
    // 全部字段提供 getter/setter；attributes 提供 get/put
    // 构造器固定为 8 参数：
    // (long buildId, long buildNo, Project project, ResolvedProjectSettings settings,
    //  EffectiveSettings effective, String triggerBranch, String triggerCommit, BuildLog log)
}
```

`EffectiveSettings` 字段固定为：`slug, branch, buildCommand, jarGlob, modulePath, dockerfilePath, composeFileName, imageRepo, tagPushEnabled, deployEnabled, envName, tagZone, home, maxConcurrentBuilds, logRetentionDays, workspaceRetention`，并提供 `workspace(long buildNo)`、`deployDir()`、`mirrorDir()`、`logFile(long buildNo)`、`today()`、`day()`。阶段实现只允许通过它取路径与时区，禁止自己拼 `CICD_HOME`。

## 3. 日志

```java
public interface BuildLog {
    void line(String text);                       // 已按阶段加前缀，已脱敏
    void stage(StageType type, StageStatus status, String message);
    Path path();                                  // {CICD_HOME}/logs/{slug}/{buildNo}.log
}
```

- 日志文件 UTF-8，行格式 `[STAGE] 内容`
- 脱敏在写入前完成（变量表里 `isSecret=true` 的值、registry 密码、git secret），替换为 `********`
- SSE 只读文件，不读数据库

## 4. REST 接口（最终形态）

M1 已有：`/api/projects`、`/api/projects/{id}/variables`、`/api/projects/{id}/config-outputs`、`/api/projects/{id}/preview`、`/api/credentials`、`/api/registries`

本契约新增：

```
POST /api/projects/{projectId}/builds        {branch?, commit?, tagPush?}  -> 202 BuildResponse
GET  /api/builds?projectId&status&page&size                              -> Page<BuildResponse>
GET  /api/builds/{id}                                                    -> BuildResponse（含 stages）
GET  /api/builds/{id}/stages                                             -> List<StageResponse>
POST /api/builds/{id}/cancel                                             -> 202
POST /api/builds/{id}/retag                                              -> 200 {tag, status, message}
GET  /api/builds/{id}/stream?offset=N                                    -> text/event-stream
GET  /api/builds/{id}/log                                                -> text/plain（脱敏后）
POST /api/projects/{projectId}/deploys        {buildId}                  -> 202 DeployRecordResponse
GET  /api/projects/{projectId}/deploys                                   -> List<DeployRecordResponse>
POST /api/webhooks/{slug}/{token}                                        -> 200/401
GET  /api/projects/{projectId}/webhook                                   -> {url, token, enabled}（受保护的展示端点）
GET  /api/settings                                                       -> SettingsResponse
PUT  /api/settings                                                       -> SettingsResponse
```

构建创建的入参形状固定：

```java
public record BuildRequest(String branch, String commit, Boolean tagPush) {}
public enum TriggerType { MANUAL, WEBHOOK }

// BuildService 必须同时提供这两个重载
Build create(long projectId, BuildRequest request);                       // = MANUAL / "manual"
Build create(long projectId, BuildRequest request, TriggerType type, String triggerBy);
```

`BuildResponse` 字段固定为：

```
id, projectId, projectSlug, buildNo, status, triggerType, triggerBy,
branch, commitSha, commitSubject, pomVersion, tagName, imageRef,
currentStage, errorStage, errorMessage, logPath,
startedAt, finishedAt, durationMs, stages[]
```

`StageResponse`：`stage, status, exitCode, message, startedAt, finishedAt`

SSE 事件名固定：`log`（`{offset, lines[]}`）、`stage`（`{stage, status, message}`）、`status`（`{status}`，终态后发送并关闭）。

## 5. 数据表归属

| 表 | 由哪个计划创建 | 说明 |
|---|---|---|
| `build`、`build_stage` | M3（V2 迁移） | M4/M5 只读写，不改结构 |
| `deploy_record` | M3（V2 迁移） | M5 写入 |
| `webhook_delivery` | M3（V2 迁移） | M6 写入 |
| `settings` | M6（V3 迁移） | 单行表，存并发/保留天数/serverBaseUrl/tagTimezone |

迁移文件只增不改。**每个版本必须在两个目录各存一份**：

```
resources/db/migration/mysql/V1__init_config.sql   ← 生产真相
resources/db/migration/h2/V1__init_config.sql      ← 开发/测试
```

- 生产 profile（`prod`）：`spring.flyway.locations=classpath:db/migration/mysql`，`ddl-auto=validate`
- 开发/测试：`classpath:db/migration/h2`，`ddl-auto=none`（schema 由 Flyway 负责，不做 Hibernate 校验）
- 两份 DDL 的表名、列名、唯一约束必须完全一致；类型按各自方言写（MySQL `BIT(1)`/`DATETIME(6)`/`TEXT`，H2 `BOOLEAN`/`TIMESTAMP(6)`/`CLOB`）
- 必须有一个 `MigrationParityTest`：解析两个目录下的所有 `V*.sql`，比对表名与列名集合，不一致即失败。这是防止两套 DDL 漂移的唯一闸门。

## 6. 错误码

统一响应体（所有错误，含框架级）固定为：

```json
{"status": 404, "code": "PROJECT_NOT_FOUND", "message": "..."}
```

`status` 与 HTTP 状态码一致，`code` 为 `UPPER_SNAKE` 或 `HTTP_{status}`，`message` 永远是非空字符串。

| code | HTTP | 含义 |
|---|---|---|
| `PROJECT_NOT_FOUND` | 404 | |
| `BUILD_NOT_FOUND` | 404 | |
| `BUILD_NOT_CANCELLABLE` | 409 | 已终态 |
| `BUILD_ALREADY_RUNNING` | 409 | 同项目已有 RUNNING |
| `PREFLIGHT_FAILED` | 409 | git/mvn/docker 探活失败 |
| `WEBHOOK_UNAUTHORIZED` | 401 | token 或签名不匹配 |
| `WEBHOOK_BRANCH_IGNORED` | 200 | 分支不匹配，返回 `{"ignored":true}` |
| `RENDER_FAILED` | 400 | 配置渲染失败（M1 已有） |
| `INVALID_PATH` | 400 | 路径越界（M1 已有） |
| `BUILD_LOG_NOT_FOUND` | 404 | 日志文件不存在 |
| `BUILD_NOT_TAGGED` | 409 | **已废弃（M6 起不再返回）**：重推 tag 改为永远 `200 {tag,status,message}`，没有 tag 时 `status=FAILED` |
| `BUILD_STAGE_NOT_FOUND` | 404 | 阶段不存在 |
| `VALIDATION_FAILED` | 400 | Bean Validation 失败；`message` 为 `字段 原因` 按字段名排序后用 `"; "` 连接 |
| `MALFORMED_JSON` | 400 | 请求体无法解析 |
| `INVALID_PARAMETER` | 400 | 参数类型不符（如路径里的 id 不是数字） |
| `PROJECT_REFERENCE_INVALID` | 400 | 项目的 `gitCredentialId` / `registryId` 指向不存在的记录 |
| `CONFIG_OUTPUT_NAME_TAKEN` | 409 | 同一项目下已有同名配置输出 |
| `CREDENTIAL_NAME_TAKEN` | 409 | Git 凭证名称重复 |
| `REGISTRY_NAME_TAKEN` | 409 | 镜像仓库名称重复 |
| `CREDENTIAL_IN_USE` | 409 | 凭证仍被项目引用，禁止删除 |
| `REGISTRY_IN_USE` | 409 | 镜像仓库仍被项目引用，禁止删除 |
| `INVALID_REGISTRY_HOST` | 400 | host 规范化后为空 |
| `SECRET_PLACEHOLDER_REJECTED` | 400 | 敏感变量的 value 传了脱敏占位符 `********`，拒绝写入以免覆盖真密钥 |
| `NOT_FOUND` | 404 | 未知路径（框架兜底） |
| `METHOD_NOT_ALLOWED` | 405 | 方法不支持 |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | Content-Type 不支持 |
| `INTERNAL_ERROR` | 500 | 未预期异常；服务端记日志，响应体**不得**包含异常类名或原始 message |
| `HTTP_{status}` | 任意 | 其余框架级 `ErrorResponse` 的兜底，`message` 用 HTTP 原因短语 |

列表接口 `GET /api/builds` 返回 `Page<BuildResponse>`，列表项的 `stages` 一律为空数组，只有详情接口带阶段，避免 N+1。

## 7. 全局配置项

```yaml
cicd:
  home: ${CICD_HOME:./data}
  secret-key: ${CICD_SECRET_KEY:}
  tag-timezone: ${CICD_TAG_TIMEZONE:Asia/Shanghai}
  max-concurrent-builds: ${CICD_MAX_CONCURRENT_BUILDS:2}
  log-retention-days: ${CICD_LOG_RETENTION_DAYS:30}
  workspace-retention: ${CICD_WORKSPACE_RETENTION:5}
  server-base-url: ${CICD_SERVER_BASE_URL:}
  pipeline:
    allow-missing-stages: ${CICD_PIPELINE_ALLOW_MISSING_STAGES:false}
  tools:
    git: ${CICD_TOOLS_GIT:}
    mvn: ${CICD_TOOLS_MVN:}
    docker: ${CICD_TOOLS_DOCKER:}
```

M3 负责把 `tag-timezone` 接入 `CicdProperties`（M1/M2 的构造是 `CicdProperties(String home, String secretKey)`，M3 改为 `CicdProperties(String home, String secretKey, String tagTimezone, Integer maxConcurrentBuilds, Integer logRetentionDays, Integer workspaceRetention, String serverBaseUrl, ToolProperties tools)` 并同步修正 M1/M2 里 `new CicdProperties(...)` 的调用与测试）。
## 9. 已知跨阶段约束

- **敏感变量的读写在前后端之间必须显式**：GET 永远不返回敏感值（只回 `hasValue`），前端编辑时必须让用户重新输入；如果请求里 `value` 等于脱敏占位符 `********`，服务端必须拒绝 400 `SECRET_PLACEHOLDER_REJECTED`，绝不允许把占位符写进库。
- **脱敏占位符是普通值，按各格式规则转义**：`.env` 里是 `SPRING_DATASOURCE_PASSWORD="********"`，YAML 里是 `password: '********'`（`*` 是别名符号，必须加引号），自定义模板里是 `********`。**不要**为了"看起来一致"去改渲染器的 `SAFE_VALUE` 或引号规则——YAML 侧无论如何都会加引号，改渲染器只会让序列化对真实值也变形。所有断言按上述实际形态写。
- **显式分支不回落**：`GitService.prepareWorkspace` 的 `ref` 非空白时只接受它（`origin/{ref}` 或该 commit），找不到直接失败；只有 `ref` 为 null/空白才按 `main` → `master` 回落。调用方（M3 的 CloneStage）必须传 `project.getDefaultBranch()` 的**原值**（可能为 null），不要传已被默认成 `main` 的 `settings.branch()`，否则用户显式填的 `develop` 被删除后会被静默替换成 main。
  - 落地方式：`build.branch` 仍是展示用的**已解析**分支（未指定时被默认成 `main`）；`BuildContextFactory` 在构造 `BuildContext` 时，若项目未配 `default_branch` 且该值就等于约定值，则把 `triggerBranch` 还原为 `null`，交给 `GitService` 做 main → master 回落。项目显式配置了 `default_branch` 时保留原值。
  - 由此 Webhook 在项目未配 `default_branch` 时同时接受 `main` 与 `master`（与克隆回落一致）；配了就只认它。
- **slug 是不可变身份键**：创建时由项目名生成并去重（`-2`、`-3`…），此后 `PUT /api/projects/{id}` 即使改 `name` 也不改 slug。`deploy/{slug}`、`repos/{slug}`、镜像路径都以 slug 为准，改名不得搬目录。前端把 slug 当只读字段展示，不要放进可编辑表单。
- **slug 长度按 code point 计（上限 64）**，不是 UTF-16 单元。`Slug.from`/`withSuffix` 保证 `codePointCount(0, length) <= 64`；对含增补平面字符的字符串，Java `.length()` 可能为 128。下游不要用 `.length() <= 64` 或其他字节限制去二次校验。
- **Docker 镜像名必须是 ASCII**（`[a-z0-9][a-z0-9._/-]*`）。项目 slug 允许中文（`订单服务`），所以当 `imageName` 为空、仓库也没有命名空间时，M4 不能直接拿 slug 当镜像名。规则：镜像名优先用 `imageName`；为空且 slug 含非 ASCII 时，M4 必须直接失败并提示"请为该项目的镜像名填写 ASCII 名称"，不要静默替换成拼音或哈希。M1 的解析预览应把这条作为可见告警。
- **路径校验不解析 symlink**：`PathGuard` 只做字面越界判断。部署目录默认由本平台独占写入；如果将来允许他人写入 `deploy/`，必须补 `toRealPath` 校验。
