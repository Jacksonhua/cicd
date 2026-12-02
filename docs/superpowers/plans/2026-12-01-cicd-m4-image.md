# M4 镜像阶段 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 实现 `StageType.IMAGE` 与 `StageType.PUSH` 两个阶段：`docker` 探活、Dockerfile 物化（仓库模式 / 平台覆盖模式）、`docker build`、`docker login`（密码只走 stdin）、`docker push`，全部通过 M2 的 `CommandRunner` 以 argv 执行，并用一套 stub docker 可执行文件在**没有安装 Docker 的机器**上完成全部自动化验收。

**Architecture:** `docker` 包是唯一知道 docker 命令行形状的地方（探活 / build / login / push），`pipeline` 包的两个阶段只做编排与状态归属，不拼命令、不拼镜像地址。Dockerfile 物化是独立组件，把「从哪来」和「写到哪」收敛到一个方法里，两种模式共用同一条路径解析（`PathGuard`）。镜像引用由 `ProjectSettingsResolver` 已经算好的 `settings.imageRepo` 与 `ctx.tag` 拼成，阶段内**不再**自行拼 registry host，避免预览与执行出现两套地址。

**Tech Stack:** 承接 M1/M2（Java 17、Spring Boot 3.3.x、JUnit 5、AssertJ、`CommandRunner`）；新增无外部依赖，docker 用系统 `docker` 可执行文件（或 `cicd.tools.docker` 指向的替代品）。

## Global Constraints

承接 M1/M2/M3 全部约束，并新增：

- **本机没有安装 Docker。任何自动化测试都不得调用真实 docker CLI 或 daemon。** 所有用例必须通过 `cicd.tools.docker` 指向临时生成的 stub 可执行文件（Windows 是 `docker.cmd`，Linux 是可执行的 `docker.sh`）运行。CI 同理。
- **真实 docker 的手工验证放到 Linux 上做**（见 Task 6 Step 6），不作为本计划任何步骤的通过条件。
- 所有 docker 命令一律 **argv 数组**执行，禁止 `sh -c` / `cmd /c` 包装，禁止字符串拼接后用空格切分。`docker version --format "{{.Server.Version}}"` 这类含 `{{ }}` 的参数能在 argv 下安全传递，正是这条约束的直接理由。
- 探活 `docker version` 必须查 **Server**：`docker --version` 在 daemon 未启动时仍返回 0，不可用于探活。探活超时 15 秒，daemon 未起要在 15 秒内失败，不允许拖到 20 分钟构建超时。
- `docker build` / `docker push` 超时 20 分钟，`docker login` 超时 2 分钟。
- **registry 密码只能经 stdin 传递**：不得出现在 argv、日志、异常消息、`argv.log`、测试断言输出中。`DockerService` 不打印 stdin 内容。
- 子进程 stdin 必须总是被关闭（有内容写完即关，无内容立即关），否则 `docker login`、`set /p` 这类读 stdin 的命令会挂到超时。
- 镜像引用只由 `settings.imageRepo() + ":" + ctx.getTag()` 组成；阶段内不得再拼 `registry.host` / `namespace`。
- Dockerfile 路径必须是工作区内的相对路径，经 `PathGuard.resolveInside(workspace, settings.dockerfilePath())` 解析；越界一律 `INVALID_PATH`。
- 覆盖写入的 Dockerfile 统一用 **LF** 行尾（Docker 解析器按行处理，CRLF 会让 `RUN a \` 续行在部分版本上出错；同时保证同一份内容在 Windows/Linux 生成的文件一致）。
- 不新增数据库表、不改 `build` / `build_stage` 结构、不新增 REST 接口、不新增迁移文件（`V3__` 以后归后续计划）。
- 失败通过**抛异常**表达（共享契约的 `StageResult` 只有 `ok/warning/skipped`），由执行器映射为 `StageStatus.FAILED`；异常消息必须带退出码与 docker 输出的末 50 行。
- 不做多平台构建、不做 buildx、不做镜像清理（见文末「范围裁剪」）。

## 与共享契约的对齐

`_shared-contract.md` 是本计划的接口真相，本计划**不新增、不改名、不改签名**：

- 使用 `StageType.IMAGE` / `StageType.PUSH`，枚举顺序以共享契约为准：`CLONE, BUILD, IMAGE, PUSH, TAG, PREPARE, DEPLOY`（`TAG` 在 `PUSH` 之后，版本号由 BUILD 分配）。
- 两个阶段实现 `StageType type()` 与 `StageResult run(BuildContext ctx) throws Exception`。
- 只写 `ctx.imageRef`（`IMAGE`），读取 `ctx.workspace` / `ctx.tag` / `ctx.project` / `ctx.settings` / `ctx.log`；中间结果不落静态变量、不落数据库。
- 返回 `StageResult.ok(...)` / `StageResult.skipped(...)`；**失败用异常表达**（契约里没有 `failed()` 工厂，这也是设计稿 `throws StageException` 的同一语义），由执行器置 `FAILED` 并阻塞后续阶段。
- 不新增 REST 接口、不改 `BuildResponse` 字段、不新增错误码。

两处**向后兼容的增量**（不属于共享契约，属于 M2 交付物，已在下方 Task 中显式标注）：

1. `CommandSpec` 增加第 5 个组件 `stdin`，并保留 4 参构造器 → M2 现有测试与调用点无需改动。**必须在 M2 现有 record 上增量添加，保留 `describe()` / `maskText()` / `toString()` 覆盖与 `workDir` 校验**；照抄一个只有 5 个组件的记录会让 `GitService` 编译失败，record 默认 `toString()` 还会把 argv/env 明文打出来。
2. `ProcessCommandRunner` 改为**显式接管 stdin**：先删掉 M2 的 `redirectInput(空设备)`，再在 `start()` 后写入 `spec.stdin()` 并**总是关闭**子进程 stdin（`stdin == null` 时也要关闭）→ 修复「读 stdin 的命令挂到超时」，同时让 `docker login --password-stdin` 真正收到密码。

## 上游依赖（实现前先确认存在）

| 来源 | 交付物 | 本计划用法 |
|---|---|---|
| M1 | `Project`（含 `dockerfileMode`/`dockerfileContent`/`registryId`）、`DockerfileMode { REPO, OVERRIDE }` | Dockerfile 物化 |
| M1 | `ResolvedProjectSettings.dockerfilePath()` / `.imageRepo()` | 路径与镜像地址 |
| M1 | `PathGuard.resolveInside` | Dockerfile 路径越界防护 |
| M1 | `RegistryService.loadPassword(long)`、`RegistryRepository` | PUSH 登录凭据 |
| M2 | `CommandSpec` / `CommandResult` / `OutputSink` / `CommandRunner` / `ProcessCommandRunner` | 所有 docker 调用 |
| M2 | `CommandResolver.docker()`、`ToolProperties`（绑定 `cicd.tools.docker`） | 可执行文件定位 |
| M3 | `Stage`、`StageType`、`StageResult`、`BuildContext`（含 `setWorkspace`/`setTag`/`setImageRef` 与全部 getter）、`BuildLog` | 阶段签名与上下文 |

`BuildContext` 的测试构造集中在 `support/StageContexts`（Task 4 创建）；若 M3 实际构造器参数顺序与假设不同，**只改那一个方法**即可，测试其余部分不受影响。

包名假设（以 M3 交付为准）：`Stage`、`StageType`、`StageResult`、`BuildContext`、`BuildLog` 都在 `com.local.cicd.pipeline`。设计稿第 3 节把「构建生命周期、状态机、日志、SSE」归到 `build` 包，因此 `BuildLog`（可能还包括 `StageStatus`）落在 `com.local.cicd.build` 也合理——若实际如此，只调整本计划各文件的 `import` 行，不改任何签名与逻辑。

## 测试策略：stub docker 可执行文件

真实 docker 不可依赖（本机未安装、CI 也不保证有 daemon），所以 docker 的行为全部用**临时生成的可执行脚本**替代：

```
DockerStub.create()
  └─ {tmp}/cicd-docker-stub-xxxx/
       docker.cmd   (Windows)  或  docker.sh  (Linux，chmod 755)
       argv.log                 ← 每次调用把 argv 追加写入（---BEGIN/---END 包裹），
                                  login 的 stdin 以 `STDIN:` 行记在同一文件里
       no-daemon / fail-build / fail-login / fail-push   ← 标记文件，控制退出码
```

- 测试里 `new CommandResolver(new ToolProperties(null, null, stub.executable()))` 就是「通过 `cicd.tools.docker` 指向它」：`CommandResolver.docker()` 优先取配置值，这一条路径与生产完全一致。
- Spring 集成测试（后续计划需要时）用 `@DynamicPropertySource` 注册同一份 stub：
  ```java
  registry.add("cicd.tools.docker", stub::executable);
  ```
- 退出码与行为由**标记文件**决定，不靠环境变量：stub 只认识 `no-daemon`、`fail-build`、`fail-login`、`fail-push` 四个标记，命中对应子命令才非零退出，其他一律 `exit 0` 并在 stdout 打 `stub-docker <子命令>`。
- 断言只读 `argv.log`（精确的 argv 序列）与 `STDIN:` 行（密码去向），不解析真实 docker 的格式输出。
- stub 内容只写 ASCII：Windows 控制台代码页会把非 ASCII 写坏，测试数据（镜像名、密码）一律 ASCII。
- **stub 覆盖的用例清单**（分布在各 Task，共 15 个，全部无需 docker）：

| # | 用例 | 所在 |
|---|---|---|
| 1 | stub 记录 argv、按标记返回退出码 | Task 1 `DockerStubTest` |
| 2 | stdin 与 argv 分开记录 | Task 1 `DockerStubTest` |
| 3 | `build` argv 精确为 `build -t <ref> -f <dockerfile> .` | Task 2 |
| 4 | `login` 密码只出现在 stdin，不在 argv | Task 2 |
| 5 | `push` 使用 imageRef | Task 2 |
| 6 | daemon 未启动：`version` 快速失败、消息含 daemon 提示 | Task 2 |
| 7 | daemon 正常：`version` 通过 | Task 2 |
| 8 | `build` 失败带退出码与末行输出 | Task 2 |
| 9 | 空密码在调用 docker 之前就被拒绝 | Task 2 |
| 10 | OVERRIDE 物化后 build 用的就是该文件 | Task 3 / Task 4 |
| 11 | IMAGE 先探活再构建，失败时不再 build | Task 4 |
| 12 | PUSH 未配置 registry → SKIPPED 且零调用 | Task 5 |
| 13 | PUSH 先 login 再 push | Task 5 |
| 14 | push 被拒 → 异常（阻塞部署），imageRef 保留 | Task 5 |
| 15 | 全链路：version→build→login→push 顺序与地址一致 | Task 6 |

## 文件结构

```
backend/src/main/java/com/local/cicd/
  exec/
    CommandSpec.java                [改] 新增 stdin 组件 + withStdin，保留 4 参构造
    ProcessCommandRunner.java       [改] start() 后总是关闭 stdin（有内容先写）
  docker/
    DockerException.java            新增  探活/构建/登录/推送失败（带退出码与输出尾部）
    DockerService.java              新增  version / build / login / push
    DockerfileException.java        新增  Dockerfile 缺失或物化失败
    DockerfileMaterializer.java     新增  REPO 校验 / OVERRIDE 覆盖写
  pipeline/
    ImageStage.java                 新增  StageType.IMAGE
    PushStage.java                  新增  StageType.PUSH
backend/src/test/java/com/local/cicd/
  support/DockerStub.java           新增  stub 可执行文件生成器与 argv 解析
  support/DockerStubTest.java       新增
  support/StageTestLog.java         新增  BuildLog 内存实现
  support/StageContexts.java        新增  BuildContext 测试构造（唯一适配点）
  exec/ProcessCommandRunnerStdinTest.java  新增
  docker/DockerServiceTest.java     新增
  docker/DockerfileMaterializerTest.java   新增
  pipeline/ImageStageTest.java      新增
  pipeline/PushStageTest.java       新增
  pipeline/ImagePushChainTest.java  新增
```

---

### Task 1: stdin 支持与 docker stub 夹具

**Files:**
- Modify: `backend/src/main/java/com/local/cicd/exec/CommandSpec.java`
- Modify: `backend/src/main/java/com/local/cicd/exec/ProcessCommandRunner.java`
- Create: `backend/src/test/java/com/local/cicd/support/DockerStub.java`
- Test: `backend/src/test/java/com/local/cicd/exec/ProcessCommandRunnerStdinTest.java`
- Test: `backend/src/test/java/com/local/cicd/support/DockerStubTest.java`

**Interfaces:**
- Consumes: M2 的 `CommandSpec` / `CommandResult` / `ProcessCommandRunner`（4 参构造必须继续可用）
- Produces:
  - `CommandSpec(..., String stdin)` + `withStdin(String)`；`CommandSpec(List, Path, Map, Duration)` 继续存在，等价于 `stdin = null`
  - `DockerStub.create() : DockerStub`、`executable() : String`、`failDaemon()`、`failOnBuild()`、`failOnLogin()`、`failOnPush()`、`healthy()`、`invocations() : List<List<String>>`、`stdinValues() : List<String>`、`flatArgv() : List<String>`
  - `DockerStub implements AutoCloseable`

- [ ] **Step 1: 写失败测试**

`ProcessCommandRunnerStdinTest.java`：

```java
package com.local.cicd.exec;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProcessCommandRunnerStdinTest {

    private static final boolean WINDOWS =
        System.getProperty("os.name").toLowerCase().contains("win");

    private final ProcessCommandRunner runner = new ProcessCommandRunner();

    @Test
    void writesStdinToProcess() {
        CommandSpec spec = WINDOWS
            ? CommandSpec.of(Path.of("."), "cmd.exe", "/v:on", "/c",
                "set /p PW= & echo GOT:!PW!")
            : CommandSpec.of(Path.of("."), "sh", "-c", "read PW; echo GOT:$PW");

        CommandResult result = runner.run(spec.withStdin("S3cret-Passw0rd"), line -> { });

        assertThat(result.success()).isTrue();
        assertThat(result.output()).contains("GOT:S3cret-Passw0rd");
    }

    /** 没有 stdin 内容时也必须关闭管道，否则读 stdin 的命令会挂到超时。 */
    @Test
    void closesStdinWhenNoInputIsGiven() {
        CommandSpec spec = WINDOWS
            ? CommandSpec.of(Path.of("."), "cmd.exe", "/v:on", "/c",
                "set /p PW= & echo DONE")
            : CommandSpec.of(Path.of("."), "sh", "-c", "read PW || true; echo DONE");

        Instant start = Instant.now();
        CommandResult result = runner.run(spec, line -> { });

        assertThat(result.timedOut()).isFalse();
        assertThat(result.success()).isTrue();
        assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(10));
    }

    @Test
    void exposesNullStdinByDefault() {
        CommandSpec spec = CommandSpec.of(Path.of("."), WINDOWS ? "cmd.exe" : "sh",
            WINDOWS ? "/c" : "-c", "echo hi");

        assertThat(spec.stdin()).isNull();
    }

    @Test
    void fourArgConstructorStillCompiles() {
        CommandSpec spec = new CommandSpec(List.of("echo"), Path.of("."),
            java.util.Map.of(), Duration.ofSeconds(5));

        assertThat(spec.stdin()).isNull();
        assertThat(spec.argv()).containsExactly("echo");
    }
}
```

`DockerStubTest.java`：

```java
package com.local.cicd.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.exec.ProcessCommandRunner;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DockerStubTest {

    private final ProcessCommandRunner runner = new ProcessCommandRunner();

    @Test
    void recordsArgvAndAppliesMarkerExitCode() {
        try (DockerStub stub = DockerStub.create().failOnPush()) {
            CommandResult build = runner.run(CommandSpec.of(Path.of("."),
                stub.executable(), "build", "-t", "demo:v1", "-f", "Dockerfile", "."), line -> { });
            CommandResult push = runner.run(CommandSpec.of(Path.of("."),
                stub.executable(), "push", "demo:v1"), line -> { });

            assertThat(build.success()).isTrue();
            assertThat(build.output()).contains("stub-docker build");
            assertThat(push.exitCode()).isEqualTo(1);
            assertThat(push.output()).contains("denied");

            assertThat(stub.invocations()).hasSize(2);
            assertThat(stub.invocations().get(0))
                .containsExactly("build", "-t", "demo:v1", "-f", "Dockerfile", ".");
            assertThat(stub.invocations().get(1)).containsExactly("push", "demo:v1");
        }
    }

    @Test
    void recordsStdinSeparatelyFromArgv() {
        try (DockerStub stub = DockerStub.create()) {
            List<String> lines = new ArrayList<>();
            runner.run(CommandSpec.of(Path.of("."), stub.executable(),
                "login", "registry.example.com", "-u", "bob", "--password-stdin")
                .withStdin("S3cret-Passw0rd"), lines::add);

            assertThat(stub.invocations().get(0))
                .containsExactly("login", "registry.example.com", "-u", "bob", "--password-stdin");
            assertThat(stub.flatArgv()).doesNotContain("S3cret-Passw0rd");
            assertThat(stub.stdinValues()).containsExactly("S3cret-Passw0rd");
        }
    }

    @Test
    void healthyClearsMarkers() {
        try (DockerStub stub = DockerStub.create().failDaemon().healthy()) {
            assertThat(runner.run(CommandSpec.of(Path.of("."), stub.executable(), "version"), l -> { })
                .success()).isTrue();
        }
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=ProcessCommandRunnerStdinTest,DockerStubTest`
Expected: 编译失败，`CommandSpec.stdin()` / `withStdin` / `DockerStub` 不存在

- [ ] **Step 3: 扩展 `CommandSpec`**

```java
package com.local.cicd.exec;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

public record CommandSpec(List<String> argv, Path workDir, Map<String, String> env,
                          Duration timeout, String stdin) {

    public CommandSpec {
        if (argv == null || argv.isEmpty()) {
            throw new IllegalArgumentException("argv 不能为空");
        }
        argv = List.copyOf(argv);
        env = env == null ? Map.of() : Map.copyOf(env);
        if (timeout == null || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout 必须为正数");
        }
    }

    /** 兼容 M2 的四参构造：不向子进程写入 stdin。 */
    public CommandSpec(List<String> argv, Path workDir, Map<String, String> env, Duration timeout) {
        this(argv, workDir, env, timeout, null);
    }

    public static CommandSpec of(Path workDir, String... argv) {
        return new CommandSpec(List.of(argv), workDir, Map.of(), Duration.ofMinutes(10));
    }

    public CommandSpec withTimeout(Duration value) {
        return new CommandSpec(argv, workDir, env, value, stdin);
    }

    public CommandSpec withEnv(Map<String, String> extra) {
        Map<String, String> merged = new java.util.HashMap<>(env);
        merged.putAll(extra);
        return new CommandSpec(argv, workDir, merged, timeout, stdin);
    }

    /** 写入子进程 stdin 后立即关闭。密码等敏感值只走这里，不走 argv。 */
    public CommandSpec withStdin(String value) {
        return new CommandSpec(argv, workDir, env, timeout, value);
    }
}
```

- [ ] **Step 4: 修改 `ProcessCommandRunner` 关闭 stdin**

在 `Process process = builder.start();` 之后、启动读取线程之前插入一行：

```java
            Process process = builder.start();
            feedStdin(process, spec.stdin());

            Thread reader = new Thread(() -> pump(process, sink, captured),
                "cmd-output-" + process.pid());
```

并新增方法（与 `pump` 同层次）：

```java
    /** 有内容先写，写完必定关闭；无内容也关闭，避免子进程一直等 stdin。 */
    private static void feedStdin(Process process, String stdin) {
        try (java.io.OutputStream out = process.getOutputStream()) {
            if (stdin != null) {
                out.write(stdin.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (java.io.IOException ignored) {
            // 进程已退出或未读取 stdin，不影响命令结果判定
        }
    }
```

`StandardCharsets` 已在文件顶部导入。注意：`docker login --password-stdin` 把 stdin 全部内容当作密码并裁掉尾部换行，所以**不追加换行符**，避免引入平台差异。

`feedStdin` 在读取线程启动前同步写入，仅适用于密码这类小载荷（远小于 64 KB 管道缓冲）。不要用它灌大文件，那样会在 `write` 上阻塞。

- [ ] **Step 5: 写 `DockerStub`**

```java
package com.local.cicd.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 生成一个假的 docker 可执行文件：把 argv 追加进 argv.log，stdin 记成 STDIN: 行，
 * 退出码由目录下的标记文件决定。测试机与 CI 都不需要真实 docker。
 */
public final class DockerStub implements AutoCloseable {

    private static final boolean WINDOWS =
        System.getProperty("os.name").toLowerCase().contains("win");

    private static final String ARGV_BEGIN = "---BEGIN";
    private static final String ARGV_END = "---END";
    private static final String STDIN_PREFIX = "STDIN:";

    private static final List<String> MARKERS =
        List.of("no-daemon", "fail-build", "fail-login", "fail-push");

    private static final String WINDOWS_SCRIPT = """
        @echo off
        setlocal enabledelayedexpansion
        set "DIR=%~dp0"
        set "CMD=%~1"
        >>"%DIR%argv.log" echo ---BEGIN
        :collect
        if "%~1"=="" goto collected
        >>"%DIR%argv.log" echo %~1
        shift
        goto collect
        :collected
        >>"%DIR%argv.log" echo ---END
        set "PW="
        set /p PW=
        if not "!PW!"=="" >>"%DIR%argv.log" echo STDIN:!PW!
        if exist "%DIR%no-daemon" (
          if /i "%CMD%"=="version" (
            echo Cannot connect to the Docker daemon at unix:///var/run/docker.sock. Is the docker daemon running? 1>&2
            exit /b 1
          )
        )
        if exist "%DIR%fail-build" (
          if /i "%CMD%"=="build" (
            echo ERROR: failed to solve: process "/bin/sh -c mvn -B package" did not complete successfully: exit code: 1 1>&2
            exit /b 1
          )
        )
        if exist "%DIR%fail-login" (
          if /i "%CMD%"=="login" (
            echo Error response from daemon: Get "https://registry.example.com/v2/": unauthorized 1>&2
            exit /b 1
          )
        )
        if exist "%DIR%fail-push" (
          if /i "%CMD%"=="push" (
            echo denied: requested access to the resource is denied 1>&2
            exit /b 1
          )
        )
        echo stub-docker %CMD%
        exit /b 0
        """;

    private static final String POSIX_SCRIPT = """
        #!/bin/sh
        set -u
        DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
        {
          echo "---BEGIN"
          for arg in "$@"; do
            echo "$arg"
          done
          echo "---END"
        } >> "$DIR/argv.log"
        if [ ! -t 0 ]; then
          PW=$(cat)
          if [ -n "$PW" ]; then
            printf 'STDIN:%s\\n' "$PW" >> "$DIR/argv.log"
          fi
        fi
        CMD="${1:-}"
        if [ -f "$DIR/no-daemon" ] && [ "$CMD" = "version" ]; then
          echo "Cannot connect to the Docker daemon at unix:///var/run/docker.sock. Is the docker daemon running?" >&2
          exit 1
        fi
        if [ -f "$DIR/fail-build" ] && [ "$CMD" = "build" ]; then
          echo 'ERROR: failed to solve: process "/bin/sh -c mvn -B package" did not complete successfully: exit code: 1' >&2
          exit 1
        fi
        if [ -f "$DIR/fail-login" ] && [ "$CMD" = "login" ]; then
          echo 'Error response from daemon: unauthorized' >&2
          exit 1
        fi
        if [ -f "$DIR/fail-push" ] && [ "$CMD" = "push" ]; then
          echo "denied: requested access to the resource is denied" >&2
          exit 1
        fi
        echo "stub-docker $CMD"
        exit 0
        """;

    private final Path dir;
    private final Path executable;

    private DockerStub(Path dir) {
        this.dir = dir;
        this.executable = dir.resolve(WINDOWS ? "docker.cmd" : "docker.sh");
    }

    public static DockerStub create() {
        try {
            Path dir = Files.createTempDirectory("cicd-docker-stub-");
            DockerStub stub = new DockerStub(dir);
            stub.writeExecutable();
            return stub;
        } catch (IOException e) {
            throw new IllegalStateException("创建 docker stub 失败", e);
        }
    }

    /** 传给 ToolProperties.docker 的值，等价于 cicd.tools.docker。 */
    public String executable() {
        return executable.toString();
    }

    public DockerStub failDaemon() {
        return marker("no-daemon");
    }

    public DockerStub failOnBuild() {
        return marker("fail-build");
    }

    public DockerStub failOnLogin() {
        return marker("fail-login");
    }

    public DockerStub failOnPush() {
        return marker("fail-push");
    }

    public DockerStub healthy() {
        MARKERS.forEach(name -> deleteQuietly(dir.resolve(name)));
        return this;
    }

    /** 每次调用一组 argv，调用顺序即返回顺序。 */
    public List<List<String>> invocations() {
        List<List<String>> calls = new ArrayList<>();
        List<String> current = null;
        for (String line : lines()) {
            if (ARGV_BEGIN.equals(line)) {
                current = new ArrayList<>();
            } else if (ARGV_END.equals(line)) {
                if (current != null) {
                    calls.add(List.copyOf(current));
                }
                current = null;
            } else if (line.startsWith(STDIN_PREFIX)) {
                // stdin 元信息，不属于 argv
            } else if (current != null) {
                current.add(line);
            }
        }
        return calls;
    }

    public List<String> stdinValues() {
        return lines().stream()
            .filter(line -> line.startsWith(STDIN_PREFIX))
            .map(line -> line.substring(STDIN_PREFIX.length()))
            .toList();
    }

    /** 所有调用里出现过的 argv 全集，用于断言「某个值从未进过 argv」。 */
    public List<String> flatArgv() {
        return invocations().stream().flatMap(List::stream).toList();
    }

    @Override
    public void close() {
        try (var paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(DockerStub::deleteQuietly);
        } catch (IOException ignored) {
            // 临时目录清理失败不影响测试结论
        }
    }

    private void writeExecutable() throws IOException {
        if (WINDOWS) {
            // cmd 对 LF 的 goto 标签处理不稳定，Windows 上显式写 CRLF
            String script = WINDOWS_SCRIPT.replace("\n", "\r\n");
            Files.writeString(executable, script, StandardCharsets.US_ASCII);
        } else {
            Files.writeString(executable, POSIX_SCRIPT, StandardCharsets.US_ASCII);
            Files.setPosixFilePermissions(executable, Set.of(
                PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
                PosixFilePermission.OWNER_EXECUTE, PosixFilePermission.GROUP_READ,
                PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_READ,
                PosixFilePermission.OTHERS_EXECUTE));
        }
    }

    private DockerStub marker(String name) {
        try {
            Files.writeString(dir.resolve(name), "", StandardCharsets.US_ASCII);
            return this;
        } catch (IOException e) {
            throw new IllegalStateException("写 stub 标记失败: " + name, e);
        }
    }

    private List<String> lines() {
        Path log = dir.resolve("argv.log");
        if (!Files.isRegularFile(log)) {
            return List.of();
        }
        try {
            return Files.readAllLines(log, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取 stub argv.log 失败", e);
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 忽略
        }
    }
}
```

实现要点，实现时不要改掉：

- `%~dp0` 以反斜杠结尾，`"%DIR%argv.log"` 因此不需要额外分隔符。Windows 上**不能用** `/` 拼路径。
- `set /p` 在没有换行符的输入上也能读全（已实测），所以 `withStdin("password")` 不加 `\n` 依然可用。
- 参数循环用 `%~1` + `shift`：`%~1` 去掉引号但仍保持「含空格的参数是一行」，所以 `C:\Program Files\Dockerfile` 会完整落成一行。
- 参数数量上限 9（cmd 的 `shift` 语义），本阶段的命令最多 7 个参数，够用；超了要改成逐个 `%~1..%~9` 展开。
- 所有 `exit /b` 都是显式码，避免 `set /p` 的 errorlevel 泄漏成退出码。
- POSIX 版 `cat` 只在 stdin 不是 tty 时读；`ProcessCommandRunner` 总是关闭 stdin，因此不会阻塞。
- 文本块里的 `\\n` 在文件里落成 `\n`（`printf` 的格式串），不要写成单反斜杠。

- [ ] **Step 6: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=ProcessCommandRunnerStdinTest,DockerStubTest,ProcessCommandRunnerTest`
Expected: PASS（4 + 3 + 5 个用例）。`ProcessCommandRunnerTest` 必须仍然通过，证明 4 参构造兼容。

- [ ] **Step 7: Commit**

```bash
git add backend/src/main/java/com/local/cicd/exec backend/src/test/java/com/local/cicd/exec/ProcessCommandRunnerStdinTest.java backend/src/test/java/com/local/cicd/support/DockerStub.java backend/src/test/java/com/local/cicd/support/DockerStubTest.java
git commit -m "feat: 命令执行层支持 stdin，新增 docker stub 夹具"
```

---

### Task 2: DockerService（探活 / build / login / push）

**Files:**
- Create: `backend/src/main/java/com/local/cicd/docker/DockerException.java`
- Create: `backend/src/main/java/com/local/cicd/docker/DockerService.java`
- Test: `backend/src/test/java/com/local/cicd/docker/DockerServiceTest.java`

**Interfaces:**
- Consumes: `CommandRunner`、`CommandResolver`、`CommandSpec`、`CommandResult`、`OutputSink`、`DockerStub`
- Produces:
  - `DockerService(CommandRunner runner, CommandResolver resolver)`
  - `void version(Path workDir)` — 查询 `{{.Server.Version}}`，失败抛 `DockerException`
  - `void build(Path contextDir, String dockerfile, String imageRef, OutputSink sink)`
  - `void login(String host, String username, String password, OutputSink sink)`
  - `void push(String imageRef, OutputSink sink)`
  - `DockerException(String message, boolean timedOut, int exitCode, String output)` + `timedOut()` / `exitCode()`（超时或未启动为 `-1`）/ `output()` / `static tail(String, int)` / `static of(String action, CommandResult, Duration)`

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.docker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.support.DockerStub;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DockerServiceTest {

    private DockerService service(DockerStub stub) {
        return new DockerService(new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, stub.executable())));
    }

    private Path workspaceWithDockerfile() throws IOException {
        Path workspace = Files.createTempDirectory("cicd-ws-");
        Files.writeString(workspace.resolve("Dockerfile"), "FROM scratch\n", StandardCharsets.UTF_8);
        return workspace;
    }

    @Test
    void buildPassesTagDockerfileAndContext() throws IOException {
        try (DockerStub stub = DockerStub.create()) {
            Path workspace = workspaceWithDockerfile();
            String dockerfile = workspace.resolve("Dockerfile").toString();
            List<String> log = new ArrayList<>();

            service(stub).build(workspace, dockerfile, "demo:v1.0.0-261201-01", log::add);

            assertThat(stub.invocations()).hasSize(1);
            assertThat(stub.invocations().get(0)).containsExactly(
                "build", "-t", "demo:v1.0.0-261201-01", "-f", dockerfile, ".");
            assertThat(log).anyMatch(line -> line.contains("stub-docker build"));
        }
    }

    @Test
    void loginSendsPasswordOnStdinOnly() {
        try (DockerStub stub = DockerStub.create()) {
            service(stub).login("registry.example.com", "bob", "S3cret-Passw0rd", line -> { });

            assertThat(stub.invocations()).hasSize(1);
            assertThat(stub.invocations().get(0)).containsExactly(
                "login", "registry.example.com", "-u", "bob", "--password-stdin");
            assertThat(stub.flatArgv()).doesNotContain("S3cret-Passw0rd");
            assertThat(stub.stdinValues()).containsExactly("S3cret-Passw0rd");
        }
    }

    @Test
    void pushUsesImageRef() {
        try (DockerStub stub = DockerStub.create()) {
            service(stub).push("registry.example.com/team/demo:v2.1.0-261201-02", line -> { });

            assertThat(stub.invocations().get(0)).containsExactly(
                "push", "registry.example.com/team/demo:v2.1.0-261201-02");
        }
    }

    @Test
    void versionFailsFastWhenDaemonIsDown() {
        try (DockerStub stub = DockerStub.create().failDaemon()) {
            Instant start = Instant.now();

            assertThatThrownBy(() -> service(stub).version(Path.of(".")))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("Cannot connect to the Docker daemon")
                .hasMessageContaining("docker 服务已启动")
                .hasMessageContaining("退出码 1");

            assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(10));
            assertThat(stub.invocations()).hasSize(1);
            assertThat(stub.invocations().get(0)).startsWith("version", "--format");
        }
    }

    @Test
    void versionPassesWhenDaemonAnswers() {
        try (DockerStub stub = DockerStub.create()) {
            service(stub).version(Path.of("."));

            assertThat(stub.invocations().get(0))
                .startsWith("version", "--format")
                .doesNotContain("--version");
        }
    }

    @Test
    void buildFailureCarriesExitCodeAndOutputTail() {
        try (DockerStub stub = DockerStub.create().failOnBuild()) {
            Path workspace = workspaceWithDockerfile();

            assertThatThrownBy(() -> service(stub).build(workspace,
                workspace.resolve("Dockerfile").toString(), "demo:v1", line -> { }))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("docker build")
                .hasMessageContaining("退出码 1")
                .hasMessageContaining("failed to solve")
                .satisfies(error -> {
                    DockerException docker = (DockerException) error;
                    assertThat(docker.exitCode()).isEqualTo(1);
                    assertThat(docker.timedOut()).isFalse();
                    assertThat(docker.output()).contains("did not complete successfully");
                });
        }
    }

    @Test
    void rejectsBlankPasswordBeforeInvokingDocker() {
        try (DockerStub stub = DockerStub.create()) {
            assertThatThrownBy(() -> service(stub).login("registry.example.com", "bob", "", l -> { }))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("密码为空");

            assertThat(stub.invocations()).isEmpty();
        }
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=DockerServiceTest`
Expected: 编译失败，`DockerService` / `DockerException` 不存在

- [ ] **Step 3: 写 `DockerException`**

```java
package com.local.cicd.docker;

import com.local.cicd.exec.CommandResult;
import java.time.Duration;
import java.util.List;

public class DockerException extends RuntimeException {

    private final boolean timedOut;
    private final int exitCode;
    private final String output;

    public DockerException(String message, boolean timedOut, int exitCode, String output) {
        super(message);
        this.timedOut = timedOut;
        this.exitCode = exitCode;
        this.output = output == null ? "" : output;
    }

    public boolean timedOut() {
        return timedOut;
    }

    public int exitCode() {
        return exitCode;
    }

    public String output() {
        return output;
    }

    /** 命令失败的统一措辞：带退出码/超时，并附上输出末 N 行。 */
    public static DockerException of(String action, CommandResult result, Duration timeout) {
        String reason = result.timedOut()
            ? "超时 " + timeout.toSeconds() + "s"
            : "退出码 " + result.exitCode();
        String detail = tail(result.output(), 50);
        return new DockerException(action + " 失败（" + reason + "）"
            + (detail.isEmpty() ? "" : "\n" + detail),
            result.timedOut(), result.exitCode(), result.output());
    }

    /** 取输出末尾若干行（跳过空行），用于 error_message；不含 stdin 内容。 */
    public static String tail(String output, int maxLines) {
        if (output == null || output.isBlank()) {
            return "";
        }
        List<String> lines = output.lines().filter(line -> !line.isBlank()).toList();
        int from = Math.max(0, lines.size() - maxLines);
        return String.join("\n", lines.subList(from, lines.size()));
    }
}
```

- [ ] **Step 4: 写 `DockerService`**

```java
package com.local.cicd.docker;

import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandRunner;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.exec.OutputSink;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.stereotype.Service;

@Service
public class DockerService {

    static final Duration PROBE_TIMEOUT = Duration.ofSeconds(15);
    static final Duration BUILD_TIMEOUT = Duration.ofMinutes(20);
    static final Duration PUSH_TIMEOUT = Duration.ofMinutes(20);
    static final Duration LOGIN_TIMEOUT = Duration.ofMinutes(2);

    private final CommandRunner runner;
    private final CommandResolver resolver;

    public DockerService(CommandRunner runner, CommandResolver resolver) {
        this.runner = runner;
        this.resolver = resolver;
    }

    /**
     * 探活：必须查 Server 版本。daemon 未启动时 docker 立即非零退出，
     * 不会拖到构建超时；`docker --version` 在这种情况下仍返回 0，故不采用。
     */
    public void version(Path workDir) {
        CommandResult result = runner.run(
            CommandSpec.of(workDir, resolver.docker(), "version", "--format", "{{.Server.Version}}")
                .withTimeout(PROBE_TIMEOUT),
            line -> { });

        if (!result.success()) {
            String reason = result.timedOut()
                ? "docker version 超时 " + PROBE_TIMEOUT.toSeconds() + "s"
                : "docker version 退出码 " + result.exitCode();
            String detail = DockerException.tail(result.output(), 20);
            throw new DockerException(
                "Docker daemon 不可用（" + reason + "）：请确认 docker 服务已启动，"
                    + "且当前用户有访问权限（Linux 下通常需要加入 docker 组）"
                    + (detail.isEmpty() ? "" : "\n" + detail),
                result.timedOut(), result.exitCode(), result.output());
        }
    }

    /** 工作区即构建上下文，`-f` 指向物化后的 Dockerfile。 */
    public void build(Path contextDir, String dockerfile, String imageRef, OutputSink sink) {
        CommandResult result = runner.run(
            CommandSpec.of(contextDir, resolver.docker(),
                    "build", "-t", imageRef, "-f", dockerfile, ".")
                .withTimeout(BUILD_TIMEOUT),
            sink);

        if (!result.success()) {
            throw DockerException.of("docker build " + imageRef, result, BUILD_TIMEOUT);
        }
    }

    /** 密码只经 stdin；argv 里只有用户名。 */
    public void login(String host, String username, String password, OutputSink sink) {
        if (password == null || password.isEmpty()) {
            throw new DockerException("registry 密码为空，无法登录 " + host, false, -1, "");
        }
        CommandResult result = runner.run(
            CommandSpec.of(Path.of("."), resolver.docker(),
                    "login", host, "-u", username, "--password-stdin")
                .withTimeout(LOGIN_TIMEOUT)
                .withStdin(password),
            sink);

        if (!result.success()) {
            throw DockerException.of("docker login " + host, result, LOGIN_TIMEOUT);
        }
    }

    public void push(String imageRef, OutputSink sink) {
        CommandResult result = runner.run(
            CommandSpec.of(Path.of("."), resolver.docker(), "push", imageRef)
                .withTimeout(PUSH_TIMEOUT),
            sink);

        if (!result.success()) {
            throw DockerException.of("docker push " + imageRef, result, PUSH_TIMEOUT);
        }
    }
}
```

注意：

- `version(Path workDir)` 而不是无参版本：`CommandSpec` 必须有真实工作目录，阶段传入工作区即可。
- `login` / `push` 不依赖工作区，用 `Path.of(".")`（JVM 当前目录）。
- `DockerException.of` 只使用 stdout+stderr 合并后的输出；docker 不会把 stdin 回显到输出，密码不会进消息。
- 四个超时是 `package-private` 常量，测试需要时可读，但**不要**为了测试注入超时。
- `cicd.tools.docker` 已在 M2 的 `application.yml` 里与 `CICD_TOOLS_DOCKER` 绑定，本任务**不需要改配置**；留空即用 PATH 上的 `docker`（Windows 上是 `docker.exe`），测试里通过 `ToolProperties` 直接注入 stub 路径。

- [ ] **Step 5: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=DockerServiceTest`
Expected: PASS（7 个用例）

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/java/com/local/cicd/docker backend/src/test/java/com/local/cicd/docker/DockerServiceTest.java
git commit -m "feat: docker 探活/构建/登录/推送服务（密码走 stdin）"
```

---

### Task 3: Dockerfile 物化（REPO / OVERRIDE）

**Files:**
- Create: `backend/src/main/java/com/local/cicd/docker/DockerfileException.java`
- Create: `backend/src/main/java/com/local/cicd/docker/DockerfileMaterializer.java`
- Test: `backend/src/test/java/com/local/cicd/docker/DockerfileMaterializerTest.java`

**Interfaces:**
- Consumes: `Project`（`dockerfileMode` / `dockerfileContent`）、`ResolvedProjectSettings.dockerfilePath()`、`PathGuard`、`DockerfileMode`
- Produces:
  - `DockerfileMaterializer.materialize(Path workspace, Project project, ResolvedProjectSettings settings) : String`
  - 返回值为物化后文件的**绝对路径字符串**，直接作为 `docker build -f` 的参数
  - 失败抛 `DockerfileException`（路径越界仍是 M1 的 `ApiException` / `INVALID_PATH`）

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.docker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.common.ApiException;
import com.local.cicd.project.DockerfileMode;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DockerfileMaterializerTest {

    private final DockerfileMaterializer materializer = new DockerfileMaterializer();

    private Project project(DockerfileMode mode, String content) {
        Project p = new Project();
        p.setName("Demo");
        p.setSlug("demo");
        p.setRepoUrl("https://example.com/demo.git");
        p.setDockerfileMode(mode);
        p.setDockerfileContent(content);
        return p;
    }

    private ResolvedProjectSettings settings(String dockerfilePath) {
        return new ResolvedProjectSettings("demo", "main", "mvn -B clean package",
            "target/*.jar", null, dockerfilePath, "docker-compose.yml", "demo", true, true, "prod");
    }

    @Test
    void repoModeUsesExistingDockerfile(@TempDir Path workspace) throws IOException {
        Path dockerfile = workspace.resolve("Dockerfile");
        Files.writeString(dockerfile, "FROM scratch\n", StandardCharsets.UTF_8);

        String resolved = materializer.materialize(workspace,
            project(null, null), settings("Dockerfile"));

        assertThat(resolved).isEqualTo(dockerfile.toAbsolutePath().normalize().toString());
        assertThat(Files.readString(dockerfile)).isEqualTo("FROM scratch\n");
    }

    @Test
    void repoModeFailsWithActionableMessageWhenMissing(@TempDir Path workspace) {
        assertThatThrownBy(() -> materializer.materialize(workspace,
            project(DockerfileMode.REPO, null), settings("Dockerfile")))
            .isInstanceOf(DockerfileException.class)
            .hasMessageContaining("Dockerfile 不存在")
            .hasMessageContaining("OVERRIDE")
            .hasMessageContaining(workspace.resolve("Dockerfile").toString());
    }

    @Test
    void overrideModeOverwritesRepoFileAndNormalizesLineEndings(@TempDir Path workspace)
        throws IOException {
        Path dockerfile = workspace.resolve("Dockerfile");
        Files.writeString(dockerfile, "FROM old\n", StandardCharsets.UTF_8);

        String resolved = materializer.materialize(workspace,
            project(DockerfileMode.OVERRIDE,
                "FROM eclipse-temurin:17-jre\r\nCOPY target/app.jar app.jar\r\n"),
            settings("Dockerfile"));

        assertThat(resolved).isEqualTo(dockerfile.toAbsolutePath().normalize().toString());
        assertThat(Files.readString(dockerfile))
            .isEqualTo("FROM eclipse-temurin:17-jre\nCOPY target/app.jar app.jar\n");
        assertThat(Files.readString(dockerfile)).doesNotContain("\r");
    }

    @Test
    void overrideModeCreatesMissingParentDirectory(@TempDir Path workspace) throws IOException {
        String resolved = materializer.materialize(workspace,
            project(DockerfileMode.OVERRIDE, "FROM scratch\n"), settings("build/Dockerfile"));

        assertThat(Path.of(resolved)).isRegularFile();
        assertThat(resolved).isEqualTo(
            workspace.resolve("build").resolve("Dockerfile").toAbsolutePath().normalize().toString());
    }

    @Test
    void overrideModeRejectsBlankContent(@TempDir Path workspace) {
        assertThatThrownBy(() -> materializer.materialize(workspace,
            project(DockerfileMode.OVERRIDE, "   "), settings("Dockerfile")))
            .isInstanceOf(DockerfileException.class)
            .hasMessageContaining("dockerfile_content 为空");
    }

    @Test
    void rejectsPathEscapingWorkspace(@TempDir Path workspace) {
        assertThatThrownBy(() -> materializer.materialize(workspace,
            project(null, null), settings("../outside/Dockerfile")))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("越界");
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=DockerfileMaterializerTest`
Expected: 编译失败，`DockerfileMaterializer` / `DockerfileException` 不存在

- [ ] **Step 3: 写实现**

`DockerfileException.java`：

```java
package com.local.cicd.docker;

public class DockerfileException extends RuntimeException {

    public DockerfileException(String message) {
        super(message);
    }

    public DockerfileException(String message, Throwable cause) {
        super(message, cause);
    }
}
```

`DockerfileMaterializer.java`：

```java
package com.local.cicd.docker;

import com.local.cicd.common.PathGuard;
import com.local.cicd.project.DockerfileMode;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.springframework.stereotype.Component;

@Component
public class DockerfileMaterializer {

    /**
     * REPO：沿用仓库里的 Dockerfile（缺失即失败）。
     * OVERRIDE：把平台内容写到同一位置，覆盖仓库文件。
     * 两种模式都返回同一处的绝对路径，交给 `docker build -f`。
     */
    public String materialize(Path workspace, Project project, ResolvedProjectSettings settings) {
        if (workspace == null) {
            throw new DockerfileException("工作区为空：CLONE 阶段未产出工作区，无法物化 Dockerfile");
        }
        Path target = PathGuard.resolveInside(workspace, settings.dockerfilePath());
        DockerfileMode mode = project.getDockerfileMode() == null
            ? DockerfileMode.REPO
            : project.getDockerfileMode();

        if (mode == DockerfileMode.OVERRIDE) {
            String content = project.getDockerfileContent();
            if (content == null || content.isBlank()) {
                throw new DockerfileException(
                    "dockerfileMode=OVERRIDE，但 dockerfile_content 为空；"
                        + "请填写 Dockerfile 内容，或把 dockerfileMode 改回 REPO");
            }
            write(target, normalizeToLf(content));
        } else if (!Files.isRegularFile(target)) {
            throw new DockerfileException("Dockerfile 不存在: " + target
                + "（约定为仓库根 Dockerfile；如需平台提供，请把 dockerfileMode 设为 OVERRIDE）");
        }

        return target.toString();
    }

    private static void write(Path target, String content) {
        try {
            Path parent = target.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(target, content, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw new DockerfileException("写入 Dockerfile 失败: " + target, e);
        }
    }

    /** Docker 按行解析 Dockerfile，统一 LF 避免 CRLF 下 `RUN a \` 续行出错。 */
    private static String normalizeToLf(String content) {
        return content.replace("\r\n", "\n").replace('\r', '\n');
    }
}
```

`PathGuard.resolveInside` 已经保证 `dockerfilePath` 必须落在工作区内，`../` 与绝对路径都会被 M1 的 `INVALID_PATH` 拒绝；不要把这里改成 `workspace.resolve(...)`。

- [ ] **Step 4: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=DockerfileMaterializerTest`
Expected: PASS（6 个用例）

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/local/cicd/docker backend/src/test/java/com/local/cicd/docker/DockerfileMaterializerTest.java
git commit -m "feat: Dockerfile 物化（仓库模式校验与平台覆盖写入）"
```

---

### Task 4: ImageStage（`StageType.IMAGE`）

**Files:**
- Create: `backend/src/test/java/com/local/cicd/support/StageTestLog.java`
- Create: `backend/src/test/java/com/local/cicd/support/StageContexts.java`
- Create: `backend/src/main/java/com/local/cicd/pipeline/ImageStage.java`
- Test: `backend/src/test/java/com/local/cicd/pipeline/ImageStageTest.java`

**Interfaces:**
- Consumes: M3 的 `Stage`、`StageType.IMAGE`、`StageResult`、`BuildContext`、`BuildLog`、`StageStatus`（共享契约第 1–3 节）；`DockerService`、`DockerfileMaterializer`、`DockerStub`
- Produces:
  - `StageTestLog implements BuildLog`：`lines()` / `contains(String)` / `text()`
  - `StageContexts.image(Path workspace, Project project, ResolvedProjectSettings settings, String tag, BuildLog log) : BuildContext`（**全计划唯一需要跟随 M3 实际构造器调整的地方**）
  - `ImageStage(DockerService docker, DockerfileMaterializer materializer)`（`@Component`）
  - `run(ctx)` 顺序固定：探活 → 物化 Dockerfile → `docker build` → `ctx.setImageRef`
  - 镜像地址 = `ctx.getSettings().imageRepo() + ":" + ctx.getTag()`
  - 失败语义：抛 `DockerException` / `DockerfileException`，`DockerException.exitCode()` 供执行器写入 `build_stage.exit_code`；消息文本本身也带退出码，执行器只用 `getMessage()` 也不丢归因

- [ ] **Step 1: 写 `StageTestLog`**

```java
package com.local.cicd.support;

import com.local.cicd.pipeline.BuildLog;
import com.local.cicd.pipeline.StageStatus;
import com.local.cicd.pipeline.StageType;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class StageTestLog implements BuildLog {

    private final List<String> lines = new CopyOnWriteArrayList<>();

    @Override
    public void line(String text) {
        lines.add(text);
    }

    @Override
    public void stage(StageType type, StageStatus status, String message) {
        lines.add("[" + type + "] " + status + " " + (message == null ? "" : message));
    }

    @Override
    public Path path() {
        return Path.of("build.log");
    }

    public List<String> lines() {
        return List.copyOf(lines);
    }

    public boolean contains(String fragment) {
        return lines.stream().anyMatch(line -> line.contains(fragment));
    }

    public String text() {
        return String.join("\n", lines);
    }
}
```

- [ ] **Step 2: 写 `StageContexts`**

```java
package com.local.cicd.support;

import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.BuildLog;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import java.nio.file.Path;

public final class StageContexts {

    private StageContexts() {
    }

    /**
     * IMAGE 阶段的前置条件：工作区已就绪（CLONE 产物）、tag 已生成（TAG 产物）。
     * 若 M3 的 BuildContext 构造顺序与此不同，只改这里。
     */
    public static BuildContext image(Path workspace, Project project,
                                     ResolvedProjectSettings settings, String tag,
                                     BuildLog log) {
        BuildContext ctx = new BuildContext(1L, 1L, project, settings, "main", "0123456789abcdef", log);
        ctx.setWorkspace(workspace);
        ctx.setTag(tag);
        return ctx;
    }
}
```

- [ ] **Step 3: 写失败测试**

`ImageStageTest.java`：

```java
package com.local.cicd.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.docker.DockerException;
import com.local.cicd.docker.DockerService;
import com.local.cicd.docker.DockerfileException;
import com.local.cicd.docker.DockerfileMaterializer;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.project.DockerfileMode;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.support.DockerStub;
import com.local.cicd.support.StageContexts;
import com.local.cicd.support.StageTestLog;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImageStageTest {

    private DockerService docker(DockerStub stub) {
        return new DockerService(new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, stub.executable())));
    }

    private Project project() {
        Project p = new Project();
        p.setName("Demo");
        p.setSlug("demo");
        p.setRepoUrl("https://example.com/demo.git");
        return p;
    }

    private ResolvedProjectSettings settings(String imageRepo) {
        return new ResolvedProjectSettings("demo", "main", "mvn -B clean package",
            "target/*.jar", null, "Dockerfile", "docker-compose.yml", imageRepo, true, true, "prod");
    }

    private Path workspaceWithDockerfile(Path workspace) throws IOException {
        Files.writeString(workspace.resolve("Dockerfile"), "FROM scratch\n", StandardCharsets.UTF_8);
        return workspace;
    }

    @Test
    void buildsImageAndStoresImageRef(@TempDir Path workspace) throws Exception {
        try (DockerStub stub = DockerStub.create()) {
            workspaceWithDockerfile(workspace);
            StageTestLog log = new StageTestLog();
            BuildContext ctx = StageContexts.image(workspace, project(), settings("demo"),
                "v1.2.0-261201-01", log);

            StageResult result = new ImageStage(docker(stub), new DockerfileMaterializer()).run(ctx);

            assertThat(result.status()).isEqualTo(StageStatus.SUCCESS);
            assertThat(ctx.getImageRef()).isEqualTo("demo:v1.2.0-261201-01");
            assertThat(stub.invocations()).hasSize(2);
            assertThat(stub.invocations().get(0)).startsWith("version", "--format");
            assertThat(stub.invocations().get(1)).containsExactly(
                "build", "-t", "demo:v1.2.0-261201-01", "-f",
                workspace.resolve("Dockerfile").toString(), ".");
            assertThat(log.contains("stub-docker build")).isTrue();
        }
    }

    @Test
    void keepsRegistryPrefixFromSettings(@TempDir Path workspace) throws Exception {
        try (DockerStub stub = DockerStub.create()) {
            workspaceWithDockerfile(workspace);
            BuildContext ctx = StageContexts.image(workspace, project(),
                settings("registry.example.com/team/demo"), "v2.1.0-261201-02", new StageTestLog());

            new ImageStage(docker(stub), new DockerfileMaterializer()).run(ctx);

            assertThat(ctx.getImageRef())
                .isEqualTo("registry.example.com/team/demo:v2.1.0-261201-02");
            assertThat(stub.invocations().get(1)).contains(
                "registry.example.com/team/demo:v2.1.0-261201-02");
        }
    }

    @Test
    void failsBeforeBuildWhenDaemonIsDown(@TempDir Path workspace) throws IOException {
        try (DockerStub stub = DockerStub.create().failDaemon()) {
            workspaceWithDockerfile(workspace);
            BuildContext ctx = StageContexts.image(workspace, project(), settings("demo"),
                "v1.2.0-261201-01", new StageTestLog());

            assertThatThrownBy(() -> new ImageStage(docker(stub), new DockerfileMaterializer()).run(ctx))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("Docker daemon 不可用");

            assertThat(stub.invocations()).hasSize(1);
            assertThat(ctx.getImageRef()).isNull();
        }
    }

    @Test
    void failsWhenRepoDockerfileIsMissing(@TempDir Path workspace) {
        try (DockerStub stub = DockerStub.create()) {
            BuildContext ctx = StageContexts.image(workspace, project(), settings("demo"),
                "v1.2.0-261201-01", new StageTestLog());

            assertThatThrownBy(() -> new ImageStage(docker(stub), new DockerfileMaterializer()).run(ctx))
                .isInstanceOf(DockerfileException.class)
                .hasMessageContaining("Dockerfile 不存在");

            assertThat(stub.invocations()).hasSize(1);
            assertThat(stub.flatArgv()).doesNotContain("build");
        }
    }

    @Test
    void overrideModeWritesDockerfileBeforeBuild(@TempDir Path workspace) throws Exception {
        try (DockerStub stub = DockerStub.create()) {
            Files.writeString(workspace.resolve("Dockerfile"), "FROM old\n", StandardCharsets.UTF_8);
            Project project = project();
            project.setDockerfileMode(DockerfileMode.OVERRIDE);
            project.setDockerfileContent("FROM eclipse-temurin:17-jre\nCOPY target/app.jar app.jar\n");
            BuildContext ctx = StageContexts.image(workspace, project, settings("demo"),
                "v1.2.0-261201-01", new StageTestLog());

            new ImageStage(docker(stub), new DockerfileMaterializer()).run(ctx);

            assertThat(Files.readString(workspace.resolve("Dockerfile")))
                .startsWith("FROM eclipse-temurin:17-jre");
            assertThat(stub.invocations().get(1))
                .contains("-f", workspace.resolve("Dockerfile").toString());
        }
    }
}
```

- [ ] **Step 4: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=ImageStageTest`
Expected: 编译失败，`ImageStage` 不存在

- [ ] **Step 5: 写 `ImageStage`**

```java
package com.local.cicd.pipeline;

import com.local.cicd.docker.DockerException;
import com.local.cicd.docker.DockerService;
import com.local.cicd.docker.DockerfileMaterializer;
import java.nio.file.Path;
import org.springframework.stereotype.Component;

@Component
public class ImageStage implements Stage {

    private final DockerService docker;
    private final DockerfileMaterializer materializer;

    public ImageStage(DockerService docker, DockerfileMaterializer materializer) {
        this.docker = docker;
        this.materializer = materializer;
    }

    @Override
    public StageType type() {
        return StageType.IMAGE;
    }

    @Override
    public StageResult run(BuildContext ctx) throws Exception {
        Path workspace = ctx.getWorkspace();
        if (workspace == null) {
            throw new DockerException("IMAGE 阶段缺少工作区：CLONE 未成功", false, -1, "");
        }
        String tag = ctx.getTag();
        if (tag == null || tag.isBlank()) {
            throw new DockerException("IMAGE 阶段缺少 tag：TAG 未成功", false, -1, "");
        }

        ctx.getLog().line("探活 docker daemon");
        docker.version(workspace);

        String dockerfile = materializer.materialize(workspace, ctx.getProject(), ctx.getSettings());
        ctx.getLog().line("使用 Dockerfile: " + dockerfile);

        String imageRef = ctx.getSettings().imageRepo() + ":" + tag;
        ctx.getLog().line("构建镜像: " + imageRef);
        docker.build(workspace, dockerfile, imageRef, ctx.getLog()::line);

        ctx.setImageRef(imageRef);
        return StageResult.ok("镜像 " + imageRef);
    }
}
```

固定顺序不能改：探活在最前（daemon 未起时不浪费物化与构建），`setImageRef` 在构建成功之后（失败时保持 `null`，PUSH 与部署都不会误用半成品）。

- [ ] **Step 6: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=ImageStageTest`
Expected: PASS（5 个用例）

- [ ] **Step 7: Commit**

```bash
git add backend/src/main/java/com/local/cicd/pipeline/ImageStage.java backend/src/test/java/com/local/cicd/pipeline/ImageStageTest.java backend/src/test/java/com/local/cicd/support/StageTestLog.java backend/src/test/java/com/local/cicd/support/StageContexts.java
git commit -m "feat: IMAGE 阶段（探活→物化→docker build→写 imageRef）"
```

---

### Task 5: PushStage（`StageType.PUSH`）

**Files:**
- Create: `backend/src/main/java/com/local/cicd/pipeline/PushStage.java`
- Test: `backend/src/test/java/com/local/cicd/pipeline/PushStageTest.java`

**Interfaces:**
- Consumes: `Stage`、`StageType.PUSH`、`StageResult`、`BuildContext`、`DockerService`、`RegistryRepository`、`RegistryService.loadPassword(long)`
- Produces:
  - `PushStage(DockerService docker, RegistryService registries, RegistryRepository registryRepository)`（`@Component`）
  - `project.registryId == null` → `StageResult.skipped("未配置镜像仓库")`，零次 docker 调用
  - 否则：`login(host, username, password)` → `push(imageRef)`，任一步失败抛 `DockerException`（**阻塞部署**）

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.local.cicd.docker.DockerException;
import com.local.cicd.docker.DockerService;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.registry.Registry;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.registry.RegistryService;
import com.local.cicd.support.DockerStub;
import com.local.cicd.support.StageContexts;
import com.local.cicd.support.StageTestLog;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PushStageTest {

    private static final long REGISTRY_ID = 7L;
    private static final String PASSWORD = "S3cret-Passw0rd";

    private DockerService docker(DockerStub stub) {
        return new DockerService(new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, stub.executable())));
    }

    private Project project(Long registryId) {
        Project p = new Project();
        p.setName("Demo");
        p.setSlug("demo");
        p.setRepoUrl("https://example.com/demo.git");
        p.setRegistryId(registryId);
        return p;
    }

    private ResolvedProjectSettings settings() {
        return new ResolvedProjectSettings("demo", "main", "mvn -B clean package",
            "target/*.jar", null, "Dockerfile", "docker-compose.yml",
            "registry.example.com/team/demo", true, true, "prod");
    }

    private RegistryRepository registryRepository() {
        Registry registry = new Registry();
        registry.setName("main");
        registry.setHost("registry.example.com");
        registry.setNamespace("team");
        registry.setUsername("bob");
        registry.setPasswordEnc("v1:encrypted-placeholder");
        RegistryRepository repository = mock(RegistryRepository.class);
        when(repository.findById(REGISTRY_ID)).thenReturn(Optional.of(registry));
        return repository;
    }

    private RegistryService registryService() {
        RegistryService service = mock(RegistryService.class);
        when(service.loadPassword(REGISTRY_ID)).thenReturn(PASSWORD);
        return service;
    }

    private BuildContext context(Project project, Path workspace, String imageRef) {
        BuildContext ctx = StageContexts.image(workspace, project, settings(),
            "v1.2.0-261201-01", new StageTestLog());
        ctx.setImageRef(imageRef);
        return ctx;
    }

    @Test
    void skipsWhenRegistryIsNotConfigured(@TempDir Path workspace) throws Exception {
        try (DockerStub stub = DockerStub.create()) {
            BuildContext ctx = context(project(null), workspace,
                "demo:v1.2.0-261201-01");

            StageResult result = new PushStage(docker(stub), registryService(), registryRepository())
                .run(ctx);

            assertThat(result.status()).isEqualTo(StageStatus.SKIPPED);
            assertThat(stub.invocations()).isEmpty();
        }
    }

    @Test
    void logsInBeforePushing(@TempDir Path workspace) throws Exception {
        try (DockerStub stub = DockerStub.create()) {
            BuildContext ctx = context(project(REGISTRY_ID), workspace,
                "registry.example.com/team/demo:v1.2.0-261201-01");

            StageResult result = new PushStage(docker(stub), registryService(), registryRepository())
                .run(ctx);

            assertThat(result.status()).isEqualTo(StageStatus.SUCCESS);
            assertThat(stub.invocations()).hasSize(2);
            assertThat(stub.invocations().get(0)).containsExactly(
                "login", "registry.example.com", "-u", "bob", "--password-stdin");
            assertThat(stub.invocations().get(1)).containsExactly(
                "push", "registry.example.com/team/demo:v1.2.0-261201-01");
            assertThat(stub.flatArgv()).doesNotContain(PASSWORD);
            assertThat(stub.stdinValues()).containsExactly(PASSWORD);
        }
    }

    @Test
    void passwordNeverReachesArgvNorBuildLog(@TempDir Path workspace) throws Exception {
        try (DockerStub stub = DockerStub.create()) {
            StageTestLog log = new StageTestLog();
            BuildContext ctx = StageContexts.image(workspace, project(REGISTRY_ID), settings(),
                "v1.2.0-261201-01", log);
            ctx.setImageRef("registry.example.com/team/demo:v1.2.0-261201-01");

            new PushStage(docker(stub), registryService(), registryRepository()).run(ctx);

            assertThat(log.text()).doesNotContain(PASSWORD);
            assertThat(stub.flatArgv()).doesNotContain(PASSWORD);
        }
    }

    @Test
    void failsAndBlocksDeployWhenPushIsDenied(@TempDir Path workspace) {
        try (DockerStub stub = DockerStub.create().failOnPush()) {
            BuildContext ctx = context(project(REGISTRY_ID), workspace,
                "registry.example.com/team/demo:v1.2.0-261201-01");

            assertThatThrownBy(() -> new PushStage(docker(stub), registryService(), registryRepository())
                .run(ctx))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("docker push")
                .hasMessageContaining("denied");

            assertThat(stub.invocations()).hasSize(2);
            assertThat(ctx.getImageRef()).isNotNull();
        }
    }

    @Test
    void failsWithoutPushWhenLoginIsRejected(@TempDir Path workspace) {
        try (DockerStub stub = DockerStub.create().failOnLogin()) {
            BuildContext ctx = context(project(REGISTRY_ID), workspace,
                "registry.example.com/team/demo:v1.2.0-261201-01");

            assertThatThrownBy(() -> new PushStage(docker(stub), registryService(), registryRepository())
                .run(ctx))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("docker login");

            assertThat(stub.invocations()).hasSize(1);
            assertThat(stub.flatArgv()).doesNotContain("push");
        }
    }

    @Test
    void failsWhenImageRefIsMissing(@TempDir Path workspace) {
        try (DockerStub stub = DockerStub.create()) {
            BuildContext ctx = context(project(REGISTRY_ID), workspace, null);

            assertThatThrownBy(() -> new PushStage(docker(stub), registryService(), registryRepository())
                .run(ctx))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("imageRef");

            assertThat(stub.invocations()).isEmpty();
        }
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=PushStageTest`
Expected: 编译失败，`PushStage` 不存在

- [ ] **Step 3: 写 `PushStage`**

```java
package com.local.cicd.pipeline;

import com.local.cicd.docker.DockerException;
import com.local.cicd.docker.DockerService;
import com.local.cicd.registry.Registry;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.registry.RegistryService;
import org.springframework.stereotype.Component;

@Component
public class PushStage implements Stage {

    private final DockerService docker;
    private final RegistryService registries;
    private final RegistryRepository registryRepository;

    public PushStage(DockerService docker, RegistryService registries,
                     RegistryRepository registryRepository) {
        this.docker = docker;
        this.registries = registries;
        this.registryRepository = registryRepository;
    }

    @Override
    public StageType type() {
        return StageType.PUSH;
    }

    @Override
    public StageResult run(BuildContext ctx) throws Exception {
        Long registryId = ctx.getProject().getRegistryId();
        if (registryId == null) {
            ctx.getLog().line("未配置 registry，跳过镜像推送");
            return StageResult.skipped("未配置镜像仓库");
        }

        String imageRef = ctx.getImageRef();
        if (imageRef == null || imageRef.isBlank()) {
            throw new DockerException("PUSH 阶段缺少 imageRef：IMAGE 阶段未成功", false, -1, "");
        }

        Registry registry = registryRepository.findById(registryId)
            .orElseThrow(() -> new DockerException(
                "镜像仓库配置不存在: id=" + registryId + "（请检查项目设置里的 registry）",
                false, -1, ""));
        String password = registries.loadPassword(registryId);

        ctx.getLog().line("登录镜像仓库: " + registry.getHost());
        docker.login(registry.getHost(), registry.getUsername(), password, ctx.getLog()::line);

        ctx.getLog().line("推送镜像: " + imageRef);
        docker.push(imageRef, ctx.getLog()::line);

        return StageResult.ok("已推送 " + imageRef);
    }
}
```

刻意与 TAG 阶段不同：镜像推送失败**不降级为 WARNING**。后续 PREPARE/DEPLOY 依赖 registry 上的镜像，这里放过等于把错误推到部署阶段才炸，违反「错误必须精确归因」。

- [ ] **Step 4: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=PushStageTest`
Expected: PASS（6 个用例）

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/local/cicd/pipeline/PushStage.java backend/src/test/java/com/local/cicd/pipeline/PushStageTest.java
git commit -m "feat: PUSH 阶段（registry 未配置跳过，登录+推送失败即阻塞）"
```

---

### Task 6: 链路验收与 Linux 手工验证

**Files:**
- Test: `backend/src/test/java/com/local/cicd/pipeline/ImagePushChainTest.java`

**Interfaces:**
- Consumes: Task 1–5 全部产物
- Produces: 无新生产代码；只为「IMAGE → PUSH」连续执行提供一份可回归的证据

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.local.cicd.docker.DockerException;
import com.local.cicd.docker.DockerService;
import com.local.cicd.docker.DockerfileMaterializer;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.registry.Registry;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.registry.RegistryService;
import com.local.cicd.support.DockerStub;
import com.local.cicd.support.StageContexts;
import com.local.cicd.support.StageTestLog;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImagePushChainTest {

    private static final long REGISTRY_ID = 7L;
    private static final String PASSWORD = "S3cret-Passw0rd";
    private static final String TAG = "v2.1.0-261201-02";
    private static final String IMAGE_REPO = "registry.example.com/team/demo";

    private DockerService docker(DockerStub stub) {
        return new DockerService(new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, stub.executable())));
    }

    private Project project() {
        Project p = new Project();
        p.setName("Demo");
        p.setSlug("demo");
        p.setRepoUrl("https://example.com/demo.git");
        p.setRegistryId(REGISTRY_ID);
        return p;
    }

    private ResolvedProjectSettings settings() {
        return new ResolvedProjectSettings("demo", "main", "mvn -B clean package",
            "target/*.jar", null, "Dockerfile", "docker-compose.yml", IMAGE_REPO, true, true, "prod");
    }

    private RegistryRepository registryRepository() {
        Registry registry = new Registry();
        registry.setName("main");
        registry.setHost("registry.example.com");
        registry.setNamespace("team");
        registry.setUsername("bob");
        registry.setPasswordEnc("v1:encrypted-placeholder");
        RegistryRepository repository = mock(RegistryRepository.class);
        when(repository.findById(REGISTRY_ID)).thenReturn(Optional.of(registry));
        return repository;
    }

    private RegistryService registryService() {
        RegistryService service = mock(RegistryService.class);
        when(service.loadPassword(REGISTRY_ID)).thenReturn(PASSWORD);
        return service;
    }

    private Path workspace(Path root) throws Exception {
        Files.createDirectories(root.resolve("target"));
        Files.writeString(root.resolve("target/app.jar"), "fake-jar", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("Dockerfile"),
            "FROM eclipse-temurin:17-jre\nCOPY target/app.jar app.jar\n", StandardCharsets.UTF_8);
        return root;
    }

    @Test
    void runsImageThenPushWithConsistentTag(@TempDir Path root) throws Exception {
        try (DockerStub stub = DockerStub.create()) {
            Path workspace = workspace(root);
            StageTestLog log = new StageTestLog();
            BuildContext ctx = StageContexts.image(workspace, project(), settings(), TAG, log);

            ImageStage image = new ImageStage(docker(stub), new DockerfileMaterializer());
            image.run(ctx);
            new PushStage(docker(stub), registryService(), registryRepository()).run(ctx);

            String imageRef = IMAGE_REPO + ":" + TAG;
            List<List<String>> calls = stub.invocations();
            assertThat(calls).hasSize(4);
            assertThat(calls.get(0)).startsWith("version", "--format");
            assertThat(calls.get(1)).containsExactly(
                "build", "-t", imageRef, "-f", workspace.resolve("Dockerfile").toString(), ".");
            assertThat(calls.get(2)).startsWith("login", "registry.example.com");
            assertThat(calls.get(3)).containsExactly("push", imageRef);

            assertThat(ctx.getImageRef()).isEqualTo(imageRef);
            assertThat(stub.stdinValues()).containsExactly(PASSWORD);
            assertThat(stub.flatArgv()).doesNotContain(PASSWORD);
            assertThat(log.text()).doesNotContain(PASSWORD);
        }
    }

    @Test
    void pushFailureKeepsImageRefForRetry(@TempDir Path root) throws Exception {
        try (DockerStub stub = DockerStub.create().failOnPush()) {
            Path workspace = workspace(root);
            BuildContext ctx = StageContexts.image(workspace, project(), settings(), TAG, new StageTestLog());

            new ImageStage(docker(stub), new DockerfileMaterializer()).run(ctx);

            assertThatThrownBy(() -> new PushStage(docker(stub), registryService(), registryRepository())
                .run(ctx))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("denied");

            assertThat(ctx.getImageRef()).isEqualTo(IMAGE_REPO + ":" + TAG);
        }
    }
}
```

- [ ] **Step 2: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=ImagePushChainTest`
Expected: PASS（2 个用例）。此时 IMAGE/PUSH 已实现，本任务应当一次通过；若失败，说明前面某步的 argv 与断言不一致，回到对应 Task 修实现而不是改断言。

- [ ] **Step 3: 全量回归**

Run: `cd backend && ./mvnw -q test`
Expected: 全部 PASS。**这一步在没装 Docker 的机器上必须通过**——如果任何一个用例在本机尝试连 docker daemon，说明 `cicd.tools.docker` 没有指向 stub，属于实现错误。

- [ ] **Step 4: Commit**

```bash
git add backend/src/test/java/com/local/cicd/pipeline/ImagePushChainTest.java
git commit -m "test: IMAGE→PUSH 链路验收（stub docker，无 daemon 依赖）"
```

- [ ] **Step 5: 静态检查硬约束**

Run: `git grep -n "\"build\"" backend/src/main`
Run: `git grep -n "password-stdin" backend/src/main`
Run: `git grep -n "log.line(password" backend/src/main || true`
Expected：`"build"` 只在 `DockerService.build` 的 argv 里出现；`password-stdin` 只在 `DockerService.login` 出现，且同行或紧邻有 `withStdin(password)`；任何地方都没有把 password 写进 `log.line(...)` 或异常消息。

- [ ] **Step 6: Linux 手工验证（不在本机做）**

在已装 docker 的 Linux 上跑一次真实镜像，确认 stub 之外的真实行为：

1. `docker version` 显式确认 daemon 可达；`docker run --rm hello-world` 确认能拉镜像。
2. 准备一个真实 Maven 项目，仓库根写 `Dockerfile`：
   ```dockerfile
   FROM eclipse-temurin:17-jre
   WORKDIR /app
   COPY target/*.jar app.jar
   ENTRYPOINT ["java", "-jar", "/app.jar"]
   ```
3. 用平台跑一次构建，确认：
   - IMAGE 阶段日志里 `docker build -t {slug}:v{pom}-{YYMMDD}-{NN} -f ... .` 与解析预览一致；
   - `docker images` 里 tag 与 `build.tag_name` 完全一致；
   - 若配了 registry，`docker login` 阶段日志里看不到密码，`ps -ef | grep docker` 期间也看不到密码参数；
   - 故意把 Dockerfile 删掉再跑一次，IMAGE 阶段应立即失败并报「Dockerfile 不存在」。
4. 验证完把手工建的镜像与 tag 清掉（`docker rmi`），不要留在机器上冒充平台产物。

---

## 验收清单

- [ ] `docker version --format "{{.Server.Version}}"` 探活失败时 IMAGE 阶段在 15 秒内失败，消息含 daemon 提示与退出码
- [ ] 探活失败时不再执行 `docker build`（`argv.log` 只有一次 `version` 调用）
- [ ] `REPO` 模式：仓库缺 Dockerfile → 失败且消息给出绝对路径 + 「改用 OVERRIDE」的提示
- [ ] `OVERRIDE` 模式：把 `dockerfile_content` 写到 `settings.dockerfilePath` 同一位置，覆盖仓库文件，行尾为 LF
- [ ] `OVERRIDE` 内容为空 → 在调用 docker 之前失败
- [ ] `docker build` 的 argv 精确为 `build -t <imageRef> -f <dockerfile> .`，工作目录为工作区
- [ ] `imageRef == settings.imageRepo + ":" + ctx.tag`，构建成功后才写入 `ctx.imageRef`
- [ ] `docker login` 的 argv 只有 `login <host> -u <user> --password-stdin`，密码只出现在 stdin
- [ ] 密码不出现在 `argv.log`、构建日志、异常消息
- [ ] `registryId == null` → PUSH 返回 `SKIPPED` 且零次 docker 调用
- [ ] `registryId != null` → 先 login 再 push；login 被拒时不执行 push
- [ ] push 被拒 → 抛 `DockerException`（执行器映射 FAILED，阻塞部署），`ctx.imageRef` 保留
- [ ] 全部测试在没有 Docker 的 Windows 机器上通过；`ProcessCommandRunnerTest`（M2）仍然通过
- [ ] 未新增数据库表、未改 `build` / `build_stage`、未新增 REST 接口
- [ ] Linux 手工验证（Task 6 Step 6）已执行并记录真实镜像 tag 与 `build.tag_name` 一致

## 本阶段的范围裁剪

- **不做 buildx / 多平台构建**：统一走 `docker build`（builder 由 daemon 默认决定）。多架构镜像需要 `--platform` 与 push 时 manifest 处理，属于后续计划，且会让 stub 断言变得无意义。
- **不做 `--platform` 参数**：目标机是单一 Linux 架构，先不引入。
- **不做镜像清理与保留策略**（`docker image prune`、按 tag 保留 N 个）：清理涉及误删风险，放到 M6 的清理策略里统一做；本阶段只产出镜像与 tag。
- **不做 registry TLS / insecure / CA 配置**：登录与推送行为完全交给 daemon 侧已有的 `daemon.json` 与系统证书；平台不写 `--tls-verify`。
- **不做镜像 digest 与体积记录**：`build` 表已有 `image_ref`，够回溯；不额外 `docker image inspect`，避免多一次外部调用与一个易碎依赖。
- **不做镜像存在性检查**：构建成功即视为产出，失败由 `docker build` 的退出码归因。
- **不做 PUSH 的 WARNING 降级**：与 TAG 阶段策略刻意相反（TAG 推送失败记 WARNING，镜像推送失败必须 FAILED），因为部署直接消费镜像。
- **不做登录态复用**：每次构建都 `docker login`，不缓存 `~/.docker/config.json`，避免多项目不同 registry 相互覆盖。
- **不做 docker 版本/权限的启动期预检**：探活发生在 IMAGE 阶段；全局预检（`PREFLIGHT_FAILED` 错误码）留在 M3/M6 的构建入口做。
