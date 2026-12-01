# 跨计划共享契约（M3–M7）

本文件是 M3–M7 实施计划的**唯一接口真相**。各计划不得自行改名或改签名；确需变更时，先在此文件登记，再写进计划。

## 1. 构建状态机

```java
public enum BuildStatus { QUEUED, RUNNING, SUCCESS, FAILED, CANCELLED, INTERRUPTED }

public enum StageStatus { PENDING, RUNNING, SUCCESS, FAILED, SKIPPED, WARNING, CANCELLED }

// 枚举顺序即执行顺序，不允许在运行时重排
public enum StageType { CLONE, BUILD, TAG, IMAGE, PUSH, PREPARE, DEPLOY }
```

规则：

- 构建启动时一次性写入 7 条 `build_stage`，全部 `PENDING`
- 阶段返回 `FAILED` → 当前阶段 FAILED，其余保持 `PENDING` 并在构建结束时标 `SKIPPED`
- 阶段返回 `WARNING` → 构建继续（目前只有 TAG 的"推送失败"用）
- 取消 → 当前阶段 `CANCELLED`，构建 `CANCELLED`
- 应用重启 → `RUNNING` 的构建置 `INTERRUPTED`

## 2. 阶段接口与上下文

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
    private final String triggerBranch;
    private final String triggerCommit;
    private final BuildLog log;

    private Path workspace;      // CLONE 写入
    private String pomVersion;   // CLONE 写入
    private String commitSha;    // CLONE 写入
    private String commitSubject;// CLONE 写入
    private String jarPath;      // BUILD 写入（相对 workspace）
    private String tag;          // TAG 写入
    private String imageRef;     // IMAGE 写入
    private Path deployDir;      // PREPARE 写入

    private final Map<String, String> attributes = new HashMap<>();
    // 全部字段提供 getter/setter；attributes 提供 get/put
}
```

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
GET  /api/settings                                                       -> SettingsResponse
PUT  /api/settings                                                       -> SettingsResponse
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

迁移文件只增不改：`V3__`、`V4__` 留给后续。

## 6. 错误码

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
  tools:
    git: ${CICD_TOOLS_GIT:}
    mvn: ${CICD_TOOLS_MVN:}
    docker: ${CICD_TOOLS_DOCKER:}
```

M3 负责把 `tag-timezone` 接入 `CicdProperties`（M1/M2 的构造是 `CicdProperties(String home, String secretKey)`，M3 改为 `CicdProperties(String home, String secretKey, String tagTimezone, Integer maxConcurrentBuilds, Integer logRetentionDays, Integer workspaceRetention, String serverBaseUrl, ToolProperties tools)` 并同步修正 M1/M2 里 `new CicdProperties(...)` 的调用与测试）。
