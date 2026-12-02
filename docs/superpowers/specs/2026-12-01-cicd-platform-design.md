# 自托管 Java/Maven CI/CD 平台 — 设计稿

- 日期：2026-12-01
- 状态：待评审
- 约束来源：`AGENTS.md`（设计契约，冲突时以本文件为准并同步更新 AGENTS.md）

## 1. 目标

给单个团队/单台机器用的轻量 CI/CD。一条链路完成：

```
git 拉取 → Maven 打包（末尾分配版本号）→ 构建镜像 → 推送镜像(可选) → 打 tag → 准备部署目录 → 启动容器
```

MVP 只支持 Java + Maven + Docker（本机）。

### 非目标（明确不做）

远程服务器部署、AI 生成 compose、多用户与角色、定时构建、可编排的任意步骤、多语言构建、Kubernetes。

## 2. 运行形态与技术栈

| 层 | 选型 |
|---|---|
| 后端 | Java 17 + Spring Boot 3（单进程，内嵌 Tomcat） |
| 前端 | React + Vite + Tailwind，独立目录 `web/` |
| 数据库 | MySQL 8（外部实例，连接串可配） |
| 迁移 | Flyway |
| 打包 | 生产环境单个 jar；前端 `npm run build` 产物复制到 `backend/src/main/resources/static` |
| 开发 | Vite dev server 代理 `/api` 到 `localhost:8080` |

Windows 开发、Linux 部署。**所有外部命令通过 `CommandRunner` 以 argv 形式执行，不拼 shell 字符串**（例外：用户在「自定义构建命令」里显式填写的命令行）。

### 关键配置项（环境变量优先于 application.yml）

| 变量 | 默认 | 说明 |
|---|---|---|
| `CICD_HOME` | `./data` | 工作区/部署目录/日志/镜像仓库根 |
| `CICD_SECRET_KEY` | 无 | AES-256-GCM 密钥，base64 的 32 字节；缺失则启动失败 |
| `CICD_TAG_TIMEZONE` | `Asia/Shanghai` | 决定 `YYMMDD` |
| `CICD_MAX_CONCURRENT_BUILDS` | `2` | 全局并发 |
| `CICD_LOG_RETENTION_DAYS` | `30` | 日志文件保留 |
| `CICD_WORKSPACE_RETENTION` | `5` | 每个项目保留最近 N 个构建工作区 |
| `SPRING_DATASOURCE_URL/USERNAME/PASSWORD` | — | MySQL |
| `CICD_SERVER_BASE_URL` | — | 生成 webhook URL 用 |

## 3. 架构与模块边界

单 Spring Boot 应用，按包划分，每个包单一职责、对外只暴露接口：

| 包 | 职责 | 依赖 |
|---|---|---|
| `project` | 项目配置 CRUD、slug 生成、约定默认值解析 | `common` |
| `variable` | 变量表 CRUD、加密存储 | `common` |
| `config` | 模板渲染（env/properties/yml/custom）、落点解析、脱敏 | `variable` |
| `git` | mirror 缓存、clone/checkout、pom 版本解析、tag/push | `exec` |
| `docker` | build/push/compose up、daemon 探活 | `exec` |
| `pipeline` | 7 个阶段实现，只编排、不含命令细节 | `git` `docker` `config` |
| `build` | 构建生命周期、状态机、队列调度、SSE、日志 | `pipeline` |
| `webhook` | 验签、去重、分支过滤 | `build` |
| `exec` | `CommandRunner`、平台命令解析、进程树终止、超时 | 无 |
| `common` | 异常、加密、路径安全（防目录穿越） | 无 |

核心接缝：

```java
public interface CommandRunner {
    CommandResult run(CommandSpec spec);   // argv, workDir, env, timeout, lineSink
}

public interface BuildExecutor {
    void submit(BuildJob job);             // MVP 实现：受控线程池
}
```

`BuildExecutor` 是将来换"独立 worker"的唯一替换点；业务层不得直接 `new Thread` 或直接 `ProcessBuilder`。

## 4. 数据模型（MySQL 8, utf8mb4）

表结构由 Flyway 管理，JPA 只做 `ddl-auto=validate`，禁止自动建表。

### 4.1 配置类

```
project
  id, name, slug(unique), repo_url, git_credential_id, default_branch,
  module_path, build_command, jar_glob,
  tag_push_enabled, registry_id, image_name,
  dockerfile_mode(REPO|OVERRIDE), dockerfile_content, dockerfile_path,
  compose_mode(REPO|OVERRIDE), compose_content, compose_path,
  deploy_enabled, env_name(default 'prod'),
  created_at, updated_at
```

**可空字段一律表示"用约定"**，不写默认值进库。解析后的值由 `ProjectSettingsResolver` 在运行时合成，供预览与执行共用同一份结果（避免预览和执行不一致）。

```
git_credential(id, name, type(SSH_KEY|HTTPS_TOKEN), username, secret_enc, created_at)
registry(id, name, host, namespace, username, password_enc, created_at)
project_variable(id, project_id, key, value_enc, is_secret, remark)   unique(project_id, key)
config_output(id, project_id, name, format(ENV|PROPERTIES|YML|CUSTOM),
              anchor(BUILD|DEPLOY), target_path, template, enabled, sort)
```

`format != CUSTOM` 时 `template` 必须为空（内容由变量表生成）；`CUSTOM` 必须有 `template`，支持 `{{key}}`。

```
tag_sequence(project_id, pom_version, seq_day, last_seq)   PK(project_id, pom_version, seq_day)
```

`seq_day` 而不是 `day`：`DAY` 是 H2/MySQL 的保留关键字，改名避免两套方言各自加引号。语义不变，仍是 `yyMMdd`。

### 4.2 运行类

```
build
  id, project_id, build_no(int, 项目内自增, 从 1 开始),
  status(QUEUED|RUNNING|SUCCESS|FAILED|CANCELLED|INTERRUPTED),
  trigger_type(MANUAL|WEBHOOK), trigger_by,
  branch, commit_sha, commit_message, pom_version,
  tag_name, image_ref, artifact_path,
  current_stage, error_stage, error_message,
  log_path, started_at, finished_at, duration_ms
  unique(project_id, tag_name)

build_stage
  id, build_id, stage, status(PENDING|RUNNING|SUCCESS|FAILED|SKIPPED|WARNING),
  exit_code, message, started_at, finished_at
  unique(build_id, stage)

deploy_record
  id, project_id, build_id, image_ref, status, message,
  config_snapshot(TEXT, 脱敏), compose_snapshot(TEXT), created_at

webhook_delivery(id, project_id, delivery_id, received_at)  unique(project_id, delivery_id)
```

注意两个不同计数器，容易混淆：

- `build.build_no`：项目内永久递增，用于展示 `#12` 与工作区目录
- tag 的 `NN`：**按 项目 + pom 版本 + 当天** 作用域，每日归零

### 4.3 并发与唯一性策略

- `build_no`：事务内按项目取 `MAX(build_no)+1` 并加行锁（`SELECT ... FROM project WHERE id=? FOR UPDATE`），避免并行触发撞号
- tag 序号：事务内 `SELECT ... FOR UPDATE` 更新 `tag_sequence` 后取 `last_seq + 1`，`(project_id, tag_name)` 唯一约束作为兜底（冲突则重试一次，仍冲突则失败）
- 调度：全局最多 `CICD_MAX_CONCURRENT_BUILDS` 个 RUNNING；同一项目同时只允许 1 个 RUNNING，其余保持 QUEUED
- 启动恢复：所有 `RUNNING` 的构建标记为 `INTERRUPTED`，`current_stage` 置 `INTERRUPTED`；`QUEUED` 的重新入队
- 删除项目：只删 DB 记录与 `workspaces` / `logs` / `repos`；`deploy/{slug}` 保留（"部署目录不能删"），删除确认框中展示该路径，由用户自行清理

## 5. 阶段细则

每个阶段统一实现：

```java
interface Stage {
    StageType type();
    StageResult run(BuildContext ctx) throws StageException;
}
```

`BuildContext` 持有工作区路径、部署目录、解析后的项目设置、变量、日志 sink。阶段**不许**自己创建线程或直接读环境变量。

### S1 CLONE（含 BUILD 落点配置渲染）

1. 探活 `git --version`
2. mirror：`repos/{slug}.git` 不存在则 `git clone --mirror <repo> <mirror>`，存在则 `git fetch --prune --tags`
3. 工作区：`workspaces/{slug}/{buildNo}` 清空后 `git clone --shared <mirror> <ws>`，再 `git checkout <commit|origin/branch>`（detached HEAD）
4. 采集 `commit_sha`、`commit_message`
5. 解析 pom 版本：从 `module_path/pom.xml` 读取，沿父链向上，支持 `${revision}` 等 properties 插值；解析失败则阶段失败并提示"请在项目设置指定模块或版本来源"
6. 渲染 `anchor=BUILD` 的配置输出到工作区（这是唯一的"配置先于打包"场景，针对要烤进镜像的项目）
7. 把 origin 改回真实仓库地址（`git remote set-url origin <repo_url>`），clone 时指向本地 mirror，tag 推送时必须用真实地址

环境约定：`GIT_TERMINAL_PROMPT=0`（否则会挂起等输入）、`GIT_ASKPASS` 不设。HTTPS 凭据通过 `-c http.extraHeader=Authorization: Basic ...` 注入；SSH 用临时 key 文件（权限 600）。文档需注明：HTTPS 方式下凭据对同机进程可见，**推荐 SSH key**。

### S2 BUILD

```
mvn -B -DskipTests -Dfile.encoding=UTF-8 [-pl <module> -am] clean package
```

- 若项目配置了 `build_command`，改为经 shell 执行（显式跨平台，需在 UI 标注）
- 超时默认 30 分钟；超时先 `destroy()`，5 秒后 `destroyForcibly()`，Windows 用 `taskkill /T /F /PID`
- 产物定位：`jar_glob` 为空时用 `target/*.jar`，排除 `*-sources.jar`、`*-javadoc.jar`、`*.original`
  - 0 个 → 失败（提示构建未产出 jar）
  - 多个 → 失败，列出候选，要求配置 `jar_glob` 或 `module_path`
- 确定后的相对路径写入 `build.artifact_path`
- **末尾分配版本号**：`v{pomVersion}-{YYMMDD}-{NN}`，写入 `ctx.tag`，供 S3 打镜像使用。分配后即使后续阶段失败也不回滚，允许序号空档。

### S3 IMAGE

1. 探活 `docker version`（daemon 未起 → 阶段失败，提示具体错误，不要卡到超时）
2. Dockerfile：
   - `REPO`：使用工作区内 `dockerfile_path`（约定 `Dockerfile`），不存在则失败
   - `OVERRIDE`：把 `dockerfile_content` 写到同一位置（覆盖仓库文件）
3. `docker build -t {imageRef} -f {dockerfile} .`，工作区为上下文；`imageRef` 使用 S2 分配的 `ctx.tag`
4. 超时 20 分钟；失败时保留 stderr 末 50 行到 `error_message`

### S4 PUSH（可选）

- 触发条件：`registry_id` 非空
- `docker login {host} -u {user} --password-stdin`（**密码只能走 stdin，禁止出现在 argv**），随后 `docker push {imageRef}`
- 失败 → 阶段 FAILED（后序部署会用到该镜像，必须阻塞；**也不会创建 git tag**）

### S5 TAG

1. `git tag -a <tag> -m "build #{buildNo} {imageRef}"`（tag 名由 S2 分配）
2. `tag_push_enabled` 且凭据可用 → `git push origin refs/tags/<tag>`

**决策：tag 在镜像链路成功后才创建。** 这样 git tag 只标记"真的产出了可部署产物"的提交。S3/S4 被关闭（未配置 Docker/registry）时，本阶段紧随 S2 运行。

**决策：tag push 失败不阻塞流水线。** 阶段状态记 `WARNING`，`message` 保留 stderr 前 20 行，UI 提供「重推 tag」。理由：本地 tag 与 DB 记录已成立，推送属于外部副作用，网络/保护分支问题不该让已完成的产物失效。tag **创建**失败则是 `FAILED`。

### S6 PREPARE

1. 确保 `deploy/{slug}` 存在
2. compose：
   - `REPO`：从工作区找 `docker-compose.yml` → `compose.yml` → `docker-compose.yaml`
   - `OVERRIDE`：用 `compose_content`，先做变量渲染（`{{key}}` 平台替换；`${KEY}` 保持原样，留给 compose 用 `.env` 替换）
3. 渲染 `anchor=DEPLOY` 的配置输出到部署目录
4. 生成/合并 `.env`：非敏感变量 + `SPRING_PROFILES_ACTIVE={env_name}`；敏感变量在**生成的配置文件里写真实值**，脱敏只作用于日志、预览与快照（在文件里写占位符会直接破坏配置）
5. `docker compose -p {slug} config -q` 校验语法，失败即失败（早于真正启动，错误更可读）
6. 写 `deploy_record`（快照脱敏）

### S7 DEPLOY

- `deploy_enabled=false` → 阶段 `SKIPPED`
- `docker compose -p {slug} up -d --remove-orphans`，工作目录为部署目录，超时 10 分钟
- 启动后等待 10 秒，执行 `docker compose ps --format json`：存在非 running 的容器 → 阶段 `WARNING` 并记录容器名与退出码；**不做自动回滚**

## 6. 版本号与 tag 算法

```
date   = 服务器时区 CICD_TAG_TIMEZONE 下的 YYMMDD
tag    = v{pomVersion}-{date}-{NN}      NN 两位补零，超过 99 自然变三位
镜像   = {registry.host}/{registry.namespace | slug}/{image_name | slug}:{tag}
本地无 registry = {image_name | slug}:{tag}
```

`registry.namespace` 为空时用项目 slug 作为仓库路径，`image_name` 为空时同样回退到 slug。

jar 名不改（由 Maven 决定，已含 pom 版本），保持可预测。

## 7. 配置生成

### 7.1 变量 → 输出

变量 key 统一**点号小写**。渲染规则：

| 输出格式 | 转换 | 示例 |
|---|---|---|
| ENV | 点号转 `_` 并大写，非法字符转 `_` | `spring.datasource.password` → `SPRING_DATASOURCE_PASSWORD` |
| PROPERTIES | 点号原样 | `spring.datasource.password=...` |
| YML | 按点号还原层级，检测冲突（既是值又是父节点 → 报错） | `spring: { datasource: { password: ... } }` |
| CUSTOM | `{{key}}` 直接替换，未定义变量报错 | — |

变量值为空字符串与"未定义"不同：空字符串合法输出 `KEY=`。

### 7.2 落点

- `DEPLOY`（默认）：相对 `deploy/{slug}/`，在 S6 渲染
- `BUILD`：相对构建工作区，在 S1 渲染

同一个渲染器，两个调用点。UI 上仍是一个「配置输出」列表，用 anchor 标签提示生效时机。

### 7.3 脱敏

- `is_secret=true` 的变量：在日志、SSE、预览、快照中替换为 `***`（按值长度输出固定 8 个 `*`，避免泄漏长度）
- 脱敏在 **日志 sink 层** 完成，不是前端做——否则原始日志文件里仍有明文

## 8. 日志与 SSE

- 每个构建写 `logs/{slug}/{buildNo}.log`，UTF-8，行前缀 `[stage] `，**不入库**
- `build.log_path` 只存路径
- SSE：`GET /api/builds/{id}/stream?offset=N`
  - `event: log` → `{offset, lines[]}`
  - `event: stage` → 阶段状态变化
  - `event: status` → 构建终态，随后关闭连接
  - 每 15 秒发 `: keep-alive`
  - 客户端保存 offset，断线重连只补增量
- 原始日志下载：`GET /api/builds/{id}/log`（同样脱敏后输出）
- 进程输出解码统一按 UTF-8；Windows 上 `mvn` 若输出 GBK 乱码，通过 `-Dfile.encoding=UTF-8` 与 `MAVEN_OPTS` 修正，不做自动编码嗅探

## 9. HTTP 接口

```
# 配置
GET/POST/PUT/DELETE  /api/projects
GET                  /api/projects/{id}
GET                  /api/projects/{id}/preview        解析预览（脱敏）
GET/POST/PUT/DELETE  /api/projects/{id}/variables
GET/POST/PUT/DELETE  /api/projects/{id}/config-outputs
GET/POST/PUT/DELETE  /api/credentials
GET/POST/PUT/DELETE  /api/registries
GET/PUT              /api/settings                     并发、保留策略

# 构建
POST  /api/projects/{id}/builds        {branch?, commit?, tagPush?}
GET   /api/builds?projectId&status&page
GET   /api/builds/{id}
POST  /api/builds/{id}/cancel
POST  /api/builds/{id}/retag           重推 tag
GET   /api/builds/{id}/stream
GET   /api/builds/{id}/log

# 部署
GET   /api/projects/{id}/deploys
POST  /api/projects/{id}/deploys       {buildId}   重新部署历史镜像

# Webhook（免认证，靠 token 自证）
POST  /api/webhooks/{slug}/{token}
```

Webhook 行为：校验 token 或 GitHub `X-Hub-Signature-256`；按 `X-GitHub-Delivery` / `X-Gitlab-Event-UUID` 去重；分支不匹配直接返回 200 且不建构建；同一 commit 已有 SUCCESS 构建时跳过并返回 200（避免重试风暴）。

## 10. 前端页面

1. **项目列表**：卡片显示最近构建状态、当前镜像 tag、最后部署时间、`#buildNo`
2. **项目详情**（Tab）：概览 / 设置 / 变量 / 配置输出 / 构建历史 / 部署记录
   - 设置为表单，默认值以灰色 placeholder 展示，留空即用约定
   - 变量表支持"敏感"开关与批量粘贴（`key=value` 逐行导入）
3. **解析预览**（抽屉）：最终命令、工作区路径、部署路径、渲染后 compose 与 .env、镜像地址，敏感值打码
4. **构建详情**：左侧阶段时间线（含耗时、退出码），右侧实时日志（自动跟随开关、搜索高亮、下载）
5. **全局设置**：凭证、镜像仓库、并发、保留策略

## 11. 错误处理

| 场景 | 行为 |
|---|---|
| 阶段非零退出 | 该阶段 FAILED，`error_stage` 记录，后续阶段 SKIPPED |
| 超时 | FAILED，`message` 标记 `TIMEOUT after {n}m` |
| 取消 | 杀进程树，当前阶段 CANCELLED，构建 CANCELLED |
| 应用重启 | RUNNING → INTERRUPTED，可一键重跑 |
| 前置探活失败 | 在 S1/S3 立刻失败，不进入长超时 |
| 凭据错误 | 识别 `Authentication failed` / `Permission denied (publickey)`，给出具体建议 |
| 磁盘不足 | 入队时检查 `CICD_HOME` 可用空间 < 2GB → 拒绝并提示 |

重跑语义：`POST /builds` 指定 `commit` 时，重新 checkout 该 commit 并**重新解析** pom 版本，产生新 build_no 与新 tag（不复用历史 tag，即使 pom 版本相同也会拿到新序号）。

## 12. 安全

- 无应用登录，由 nginx + 前置统一认证保护；webhook 路径在 nginx 中显式跳过该认证
- 加密：AES-256-GCM，密文格式 `v1:{base64(iv|ct)}`，仅 `CICD_SECRET_KEY` 可解
- 路径安全：`slug` 只允许 `[a-z0-9-]`；所有 target_path 解析后必须位于基准目录内，否则拒绝
- 端口/卷不自动改写，交给 compose，但预览中展示最终内容

## 13. 测试策略

**单元测试（主力）**

- tag 计算：跨天重置、同版本递增、`(project, tag)` 冲突重试
- pom 版本解析：单模块、父链继承、`${revision}`、解析失败
- 变量渲染：env/properties/yml 三种、层级冲突、空值、非法 key
- 脱敏：日志、快照、预览三处一致
- 路径解析：BUILD/DEPLOY 锚点、目录穿越拒绝
- 约定解析：null → 约定值；显式值优先

**集成测试（关键技巧：stub 二进制）**

用 Testcontainers 起 MySQL，用**假的可执行文件**替代 `git`/`mvn`/`docker`：

- `mvn` stub：创建 `target/app.jar`，按参数输出可预期日志
- `docker` stub：记录 argv 到文件，返回预设退出码
- `git`：用真实 git + 临时裸仓库（真实行为比 stub 更有价值）

这样可在 CI 里跑完整 7 阶段而不依赖 Docker daemon 与 Maven 仓库。

**手工验证**：Linux 上一次真实全流程（含 registry 推送与 compose 启动）。

## 14. 实施顺序

| 里程碑 | 内容 | 验收 |
|---|---|---|
| M1 | 骨架、Flyway、项目/变量/配置输出 CRUD、约定解析 + 预览 | 预览输出的命令与路径正确 |
| M2 | exec 层、git mirror/clone、pom 版本、tag 生成 | 本地裸仓库可 clone 并产出正确 tag |
| M3 | Maven 构建、日志文件、SSE | 前端实时看到 mvn 输出 |
| M4 | docker build / push | 镜像 tag 与版本号一致 |
| M5 | 配置渲染、部署目录、compose 校验与启动 | 改配置重启即可生效，无需重建镜像 |
| M6 | webhook、取消、重跑、清理策略 | 并发与去重符合预期 |
| M7 | 前端打磨、Linux 部署脚本 | 单 jar 上线，nginx 反向代理可用 |

## 15. 已确认的决策清单

1. 固定 7 阶段，阶段不可增删排序
2. 配置渲染默认落在部署目录（外部化配置），`BUILD` 锚点为显式可选
3. tag push 失败记 WARNING，不阻塞镜像产出
4. 版本号 `v{pomVersion}-{YYMMDD}-{NN}`，DB 为唯一账本
5. 变量 key 点号小写，单表驱动 env/properties/yml
6. 日志写文件 + SSE，不逐行入库
7. 无登录，webhook 自验签；凭证 AES-GCM 加密
8. `null` = 用约定，默认值不入库
9. 部署失败不自动回滚，提供"重部署历史镜像"
10. 单进程 + 线程池执行，`BuildExecutor` 为唯一替换点
