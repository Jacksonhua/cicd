# M2 交付说明：执行层与 Git

- 完成日期：2026-12-02
- 分支：`m2-exec-git` → 合并至 `main`
- 里程碑 tag：`m2`
- 测试：**158** 个用例，0 失败（H2，不需要 Docker）

## 能做什么

M1 只管理配置数据，M2 才开始真正碰机器。现在平台具备：

| 能力 | 入口 |
|---|---|
| 跨平台执行外部命令 | `exec.CommandRunner` / `ProcessCommandRunner` |
| 定位 git/mvn/docker 可执行文件 | `exec.CommandResolver`（支持 `cicd.tools.*` 覆盖） |
| 解析 pom 版本（父链、`${revision}`） | `git.PomVersionReader` |
| 生成 tag 名并按日分配序号 | `git.TagNameGenerator` / `TagSequenceStore` |
| 镜像缓存 + 独立工作区克隆 | `git.GitService.prepareWorkspace` |
| 创建/推送注解 tag | `git.GitService.createAnnotatedTag` / `pushTagWithDetails` |
| 端到端验收 | `pipeline.ReleaseTagWorkflow`（仅验收，不接流水线） |

## 关键行为约定

- 命令一律 **argv 数组**执行，不拼 shell 字符串；`.cmd/.bat` 在 Windows 上由执行器包 `cmd.exe /c`
- 子进程只继承白名单环境变量，`GIT_TERMINAL_PROMPT=0` 强制注入
- 超时后先快照 `descendants()` 再杀整棵进程树，最后有界等待，绝不无限挂起
- 敏感参数与输出统一走 `CommandSpec.describe()` / `maskText()`：URL userinfo、`http.extraHeader`、`Authorization: Basic`、`--password` 后的值都会替换成 `***`
- 显式分支不回落：`ref` 非空只认它，找不到就失败；`ref` 为空才按 `main` → `master` 回落
- tag 序号作用域 = 项目 + pom 版本 + 当天；分配在独立事务里提交，失败不回滚，允许空档
- tag 创建失败 = 失败；tag 推送失败 = 警告（`TagOutcome` 带脱敏后的原因）

## 与计划的偏离（均已同步回计划文档）

1. **执行器加固**：超时快照后杀树、`Capture` 同步捕获、脱敏 `toString`、拒绝空 argv/空 workDir
2. **`Platform` 工具类**：`CommandResolver` 与 `ProcessCommandRunner` 共用平台判断（`Locale.ROOT`）
3. **`PomVersionReader` 增加 `both.xml` 夹具**：钉住"project 版本优先于 parent 版本"
4. **`TagSequenceStore` 改为单事务 `REQUIRES_NEW`**：避免 MySQL RR 间隙锁自锁；只重试主键冲突
5. **git 安全面收窄**：鉴权参数只给 clone/fetch/push；`remote set-url` 剥 userinfo；异常输出脱敏
6. **tag 自带身份**：`-c user.name/-c user.email`，不依赖主机全局 git config
7. **`WorkflowResult` 字段 `clone` → `cloneResult`**：Java 禁止 record 组件与 `Object.clone()` 同名

## 已知限制 / M3 前置

以下不影响 M2 验收，但在 M3 开工前必须处理（细节见各计划文档）：

1. **取消 API 尚未贯通**：`CommandRunner` 只有 `run(spec, sink)`。M3 开工第一步加 `run(runKey,...)` / `cancel(runKey)` 的 **default 方法**，并让 `GitService`/`DockerService` 传 runKey；否则取消只对 BUILD 生效。
2. **不得整体替换 `ProcessCommandRunner`**：只能增量加登记与 `.cmd` 包装，保留脱敏、超时快照、并发捕获。
3. **分支 ref 传递**：`build.branch` 只做展示；CloneStage 必须传原始 `defaultBranch`（可空），否则 master 回落失效。
4. **stdin 归属 M4**：M4 先删掉空设备重定向，再写密码并总是关闭；否则 `docker login --password-stdin` 拿到 EOF。
5. **retag 语义**：只能对已终态且成功的构建重推，并使用独立工作区，避免删除正在使用的工作区。
6. **`error_message` 落库前需脱敏**：日志 sink 的脱敏不覆盖结构化字段。
7. **`repoUrl` 内嵌凭据应在建项目时拒绝**，或转存为凭据；否则首次构建成功、后续 fetch 失败。

## 里程碑后修复

- **SSH 凭据已生效**：`SSH_KEY` 不再等同无凭据。私钥写入 `{CICD_HOME}/tmp/ssh/{uuid}.key`（目录 700、文件创建即 600），联网命令结束（含失败）即删；`core.sshCommand` 只携带该临时文件与 `{CICD_HOME}/ssh/known_hosts`（TOFU，需 OpenSSH 7.6+）。崩溃遗留 key 按 2 小时 mtime 清理；带口令的旧 PEM 与 OpenSSH 新格式私钥都会在落盘前被拒绝。原「M3 前必须处理」条目已关闭。

## 如何验证

Windows：

```powershell
cd backend
$env:JAVA_HOME="C:\Program Files\Java\jdk-17"
.\mvnw.cmd test          # 158 个用例
```

Linux / macOS：

```bash
cd backend
./mvnw -B test           # 158 个用例
```

单个类：`./mvnw test -Dtest=GitServiceTest`（Windows 用 `mvnw.cmd`）。

M2 不依赖 Docker、MySQL 或网络；git 测试使用临时裸仓库。
