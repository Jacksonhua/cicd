# AGENTS.md

自托管 CI/CD 平台（内部工具，MVP）。本文件是**设计契约**：仓库目前无代码，实现时不要偏离以下已确认的决策。

## 技术栈

- 后端：Java 17 + Spring Boot 3
- 前端：React + Vite + Tailwind（独立目录，非 Thymeleaf）
- 数据库：MySQL 8（生产），连接串必须可配置，**不要绑死 localhost**；开发与测试用 **H2 内存库（MySQL 兼容模式）**，不安装 Docker
- 迁移双份：`db/migration/mysql` 与 `db/migration/h2`，表名列名必须一致，由 `MigrationParityTest` 守卫；生产 `ddl-auto=validate`，开发/测试 `ddl-auto=none`
- 目标机：Windows 上开发，最终部署 Linux。**禁止硬编码 `bash`、`/`、`\n` 换行**，所有外部命令、路径拼接、换行符走统一执行器封装（Windows `cmd`/PowerShell，Linux `bash`）

## 流水线（固定 7 阶段，每阶段可开关）

```
1 拉代码 → 2 mvn 打包（末尾分配版本号）→ 3 构建镜像 → 4 推送镜像(可选)
→ 5 打 tag → 6 准备部署目录 → 7 启动容器
```

顺序不可调换，三个原因：

- **构建不掺配置**：配置渲染属于阶段 6，不在 `mvn package` 之前。`application-prod.yml` 走 Spring 外部化配置（`file:./config/`），不打进 jar。
- **版本号先行、tag 后置**：镜像 tag 必须等于 git tag，所以版本号在阶段 2 末尾分配（写进 `ctx.tag`），git tag 等到阶段 3/4 成功后由阶段 5 创建。这样 tag 只标记"真的产出了可部署产物"的提交；未配置 Docker 时阶段 3/4 跳过，tag 紧随打包。**分配过的序号不回滚，允许空档。**
- **错误必须精确归因**到某一个阶段。阶段 6 失败不得影响已打好的 tag 和镜像。构建状态机要能回答"挂在哪一步、退出码多少"。

## 版本号与 tag

```
tag = v{pomVersion}-{YYMMDD}-{NN}     例: v1.2.0-261201-01
作用域 = 项目 + pom 版本 + 当天，当天已有则 NN 自增
```

- 唯一性以 DB 为准（`(project_id, tag_name)` 唯一约束 + 当天最大值重试），**不要靠数 git tag 判断**
- git tag、jar 名、镜像 tag 复用同一个版本号
- 推 tag 是项目级开关，push 失败单独记为一步错误，不回滚镜像

## 约定优于配置（核心原则）

- DB 中 `null` = 使用约定，**绝不把默认值复制进数据库**，否则以后改约定对老项目失效
- UI 上默认值显示为灰色 placeholder，留空即用约定
- 必须有「解析预览」：展示最终命令、路径、compose、.env（敏感值打码）。没有它，约定就是黑箱

默认约定：

| 项 | 约定 |
|---|---|
| 分支 | `main`，不存在则 `master` |
| 构建 | `mvn -B -DskipTests clean package`；多模块加 `-pl <module> -am` |
| 产物 | `target/*.jar`，排除 `*-sources.jar`、`*.original` |
| 镜像 | `{registry}/{project}:{tag}`，无 registry 则 `{project}:{tag}` |
| Dockerfile | 仓库根 `Dockerfile`；平台覆盖时写入工作区同一位置 |
| compose | 依次找 `docker-compose.yml` → `compose.yml` → `docker-compose.yaml` |
| 部署 | `docker compose -p {project} up -d --remove-orphans` |
| 环境 | 单环境，固定 `prod` |

目录（`CICD_HOME`，默认 `./data`）：

- `workspaces/{project}/{buildNo}/` 一次性，可删
- `deploy/{project}/` 永久，人肉可读可接手（`compose` + `.env` + `config/` + 数据卷）
- `logs/{project}/{buildNo}.log` 按策略保留
- `repos/{project}/` 本地镜像仓库，增量 fetch

硬规矩：**构建区可删，部署目录不能删。**

## 配置生成（不要改动这个模型）

一张变量表驱动全部输出。变量 key 统一**点号小写**（`spring.datasource.password`），渲染时转换：

- `.env` / properties → `SPRING_DATASOURCE_PASSWORD`（依赖 Spring relaxed binding）
- yml → 还原层级 `spring.datasource.password`

一张表两种格式，不许要求用户填两套命名。

输出落点是枚举，不是布尔：

- `DEPLOY`（默认）：相对部署目录，如 `config/application-prod.yml`、`.env`
- `BUILD`：相对构建工作区，如 `src/main/resources/...`

生成 `.env` 时自动补 `SPRING_PROFILES_ACTIVE=prod`，否则 `application-prod.yml` 不会被加载。`.env`（compose 变量替换）与 `env_file`（注入容器环境）是两回事，别混。

## 安全

- **不做登录**：部署在 nginx 后，由前置统一认证负责
- 因此 webhook 路径必须绕过该认证，靠自身 token / GitHub HMAC 验签 + 分支过滤 + 提交去重
- 但 DB 里的 git 凭证、registry 密码、敏感变量必须 AES-GCM 加密存储，密钥来自配置或环境变量，**不要因为"内网"就明文**
- **SSH 凭据已生效**：私钥解密后只写到 `{CICD_HOME}/tmp/ssh/{uuid}.key`（目录 700、文件创建即 600，Windows 跳过权限设置），命令结束（含失败）立即删除，崩溃遗留按 2 小时 mtime 清理；只把文件路径通过 `core.sshCommand` 交给联网命令，私钥内容不进入 argv、日志或异常。host key 为 TOFU，固定使用 `{CICD_HOME}/ssh/known_hosts`（需 OpenSSH 7.6+）
- 带口令的私钥暂不支持（无 agent 会卡 stdin）：旧 PEM 的 `ENCRYPTED` 与 OpenSSH 新格式载荷里的 `ciphername != none` 都会在落盘前拒绝，提示使用 ssh-agent 或去掉口令
- 部署记录保存渲染后配置快照（敏感值脱敏），用于回溯

## 日志

构建输出写文件，**不要逐行 insert 进 MySQL**（mvn 输出上万行会拖垮库）。DB 只存日志路径和阶段元信息，SSE 从文件 tail 推送。

## MVP 不做

远程服务器部署、AI 生成 compose、多用户与角色、定时构建、插件式可编排步骤。当前只做本机 Docker + 固定阶段。

## 文档与计划

- 设计稿：`docs/superpowers/specs/2026-12-01-cicd-platform-design.md`
- 实施计划按里程碑拆分，必须按 M1→M7 顺序执行，每份独立可交付：
  `2026-12-01-cicd-m1-foundation.md`、`m2-exec-git.md`、`m3-build-core.md`、`m4-image.md`、`m5-deploy.md`、`m6-webhook-ops.md`、`m7-frontend.md`（均在 `docs/superpowers/plans/`）
- **跨计划接口以 `docs/superpowers/plans/_shared-contract.md` 为准**。要改枚举、`BuildContext`、`Stage` 签名、REST 字段或事件名，先改契约，再改计划与代码；不要在单个计划里单独改。
- **前端视觉以 `docs/mockups/preview.html` 为准**（四屏已定稿，截图在 `docs/mockups/shots/`）。主题为浅色纸感 + 深色日志面板，唯一强调色是氧化橙 `#C2410C`；不要引入渐变、圆角卡片堆叠或第二强调色。

## 进度记录（强制）

每完成一个任务，必须按顺序做三件事，并在同一个提交里落地：

1. 修改 `docs/progress.json`：把该任务 `status` 置 `done`，补上提交 hash 与一行备注；更新顶层的 `updated` 与 `currentMilestone`
2. 运行 `powershell -ExecutionPolicy Bypass -File scripts/build-progress.ps1`，重新生成 `docs/PROGRESS.md` 与 `docs/progress.html`
3. 提交这三个文件（`docs/progress.json`、`docs/PROGRESS.md`、`docs/progress.html`）

不要手改 `docs/PROGRESS.md` 或 `docs/progress.html`（它们由脚本生成）。不要只更新 `.superpowers/` 下的临时账本——那是协调者的恢复用草稿，被 gitignore，团队与后续会话看不到。

里程碑完成时，额外更新 `docs/progress.json` 里该里程碑的 `status`，并跑一次脚本。

## 命令

Windows：

```powershell
cd backend; .\mvnw.cmd test                      # 全量测试（H2，不需要 Docker）
cd backend; .\mvnw.cmd test -Dtest=SecretCipherTest
$env:CICD_SECRET_KEY="<32字节base64>"; cd backend; .\mvnw.cmd spring-boot:run
powershell -ExecutionPolicy Bypass -File demo\m1-demo.ps1
powershell -ExecutionPolicy Bypass -File scripts\build-progress.ps1
```

Linux / macOS：

```bash
cd backend && ./mvnw -B test                     # 全量测试（H2，不需要 Docker）
cd backend && ./mvnw -B test -Dtest=SecretCipherTest
export CICD_SECRET_KEY="$(openssl rand -base64 32)"
cd backend && ./mvnw spring-boot:run
./demo/m1-demo.sh
python3 scripts/build-progress.py
```

生产启动（两种环境相同）：`SPRING_PROFILES_ACTIVE=prod` + `SPRING_DATASOURCE_*`（MySQL）。

脚本按环境分别维护：`demo/m1-demo.ps1` 与 `demo/m1-demo.sh` 行为一致，`scripts/build-progress.ps1` 与 `scripts/build-progress.py` 输出一致。
