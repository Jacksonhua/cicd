# M2 执行层与 Git 域 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 建成跨平台命令执行层（超时、输出流、进程树终止）、git 镜像缓存与工作区克隆、Maven 版本解析、tag 序号生成与推送，并用一个"只做 clone→解析→打 tag"的工作流验收。

**Architecture:** `exec` 包是唯一的进程出口，所有外部命令以 **argv 数组**执行，不拼 shell 字符串。`git` 包只依赖 `exec` 与 `common`，不认识构建与部署。工作区是耗材、`repos/{slug}.git` 是增量缓存、`deploy/` 不在本阶段出现。

**Tech Stack:** 承接 M1（Java 17、Spring Boot 3.3.x、MySQL、Flyway、JUnit 5、AssertJ、MockMvc）；本阶段新增无外部依赖，git 用系统 `git` 可执行文件。

## Global Constraints

承接 M1 全部约束，并新增：

- 内置命令一律 argv 数组执行；**禁止** `sh -c` / `cmd /c` 包装，除非用户显式填了自定义命令行
- 子进程输出统一按 UTF-8 解码；输出捕获上限 256 KB，超出追加 `…(truncated)`，流式 sink 不受此限
- 每个命令必须带超时；超时后先 `destroy()`，5 秒后 `destroyForcibly()`，并对 `ProcessHandle.descendants()` 逐个终止
- 环境变量采用**白名单**传递（PATH、PATHEXT、SystemRoot、windir、SystemDrive、TEMP、TMP、HOME、USERPROFILE、JAVA_HOME、MAVEN_OPTS、DOCKER_HOST、DOCKER_CONFIG、LANG、LC_ALL），不继承整个父进程环境
- `GIT_TERMINAL_PROMPT=0` 必须注入，否则凭据缺失时 git 会挂起等输入
- 不新增数据库表；tag 序号复用 M1 的 `tag_sequence`
- 本阶段不产生 `build` 记录（那是 M3）
- 测试里创建临时 git 仓库必须使用真实 `git`，不要 stub git

---

## 文件结构

```
backend/src/main/java/com/local/cicd/
  exec/
    CommandSpec.java            命令描述（argv/工作目录/env/超时）
    CommandResult.java          退出码、是否超时、耗时、捕获输出
    OutputSink.java             逐行输出的函数式接口
    CommandRunner.java          接口
    ProcessCommandRunner.java   ProcessBuilder 实现
    ToolProperties.java         cicd.tools.{git,mvn,docker} 覆盖
    CommandResolver.java        按平台选可执行文件名
  git/
    GitException.java
    GitAuth.java                凭据（HTTPS token / SSH key）
    CloneResult.java            工作区、commit、subject、pom 版本
    PushStatus.java             PUSHED / SKIPPED / FAILED
    TagOutcome.java             tag 名、推送状态、推送错误
    PomVersionReader.java       pom 解析（父链、properties 插值）
    PomVersionException.java
    TagNameGenerator.java       v{pom}-{yyMMdd}-{NN}
    TagSequenceStore.java       按项目+版本+当天自增序号（JPA 悲观锁）
    TagSequence.java            序号实体
    TagSequenceId.java          复合主键
    TagSequenceRepository.java  带 PESSIMISTIC_WRITE 查询
    GitService.java             mirror / clone / tag / push
  pipeline/
    ReleaseTagWorkflow.java     M2 验收用的组合工作流
backend/src/test/java/com/local/cicd/
  support/GitFixture.java       临时裸仓库夹具
  exec/ProcessCommandRunnerTest.java
  exec/CommandResolverTest.java
  git/PomVersionReaderTest.java
  git/TagNameGeneratorTest.java
  git/TagSequenceStoreIT.java
  git/GitServiceTest.java
  pipeline/ReleaseTagWorkflowIT.java
```

---

### Task 1: 命令执行层

**Files:**
- Create: `backend/src/main/java/com/local/cicd/exec/CommandSpec.java`
- Create: `backend/src/main/java/com/local/cicd/exec/CommandResult.java`
- Create: `backend/src/main/java/com/local/cicd/exec/OutputSink.java`
- Create: `backend/src/main/java/com/local/cicd/exec/CommandRunner.java`
- Create: `backend/src/main/java/com/local/cicd/exec/ProcessCommandRunner.java`
- Test: `backend/src/test/java/com/local/cicd/exec/ProcessCommandRunnerTest.java`

**Interfaces:**
- Consumes: 无
- Produces:
  - `CommandSpec(List<String> argv, Path workDir, Map<String,String> env, Duration timeout)` + `CommandSpec.of(Path, String...)`、`withTimeout(Duration)`、`withEnv(Map)`
  - `CommandResult(int exitCode, boolean timedOut, Duration duration, String output)` + `success()`
  - `OutputSink.accept(String line)`
  - `CommandRunner.run(CommandSpec, OutputSink) : CommandResult`（不因非零退出抛异常）
  - `ProcessCommandRunner` 为 `@Component`

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.exec;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProcessCommandRunnerTest {

    private static final boolean WINDOWS =
        System.getProperty("os.name").toLowerCase().contains("win");

    private final ProcessCommandRunner runner = new ProcessCommandRunner();

    private CommandSpec shell(String command) {
        return WINDOWS
            ? CommandSpec.of(Path.of("."), "cmd.exe", "/c", command)
            : CommandSpec.of(Path.of("."), "sh", "-c", command);
    }

    @Test
    void capturesExitCodeAndOutput() {
        List<String> lines = new ArrayList<>();

        CommandResult result = runner.run(shell("echo hello && exit 3"), lines::add);

        assertThat(result.exitCode()).isEqualTo(3);
        assertThat(result.timedOut()).isFalse();
        assertThat(result.success()).isFalse();
        assertThat(result.output()).contains("hello");
        assertThat(lines).contains("hello");
    }

    @Test
    void reportsSuccessForZeroExit() {
        CommandResult result = runner.run(shell("echo ok"), line -> { });

        assertThat(result.success()).isTrue();
        assertThat(result.exitCode()).isZero();
    }

    @Test
    void passesOnlyAllowlistedEnvironment() {
        CommandResult result = runner.run(
            shell(WINDOWS ? "echo %CICD_TEST_VAR%" : "echo $CICD_TEST_VAR")
                .withEnv(Map.of("CICD_TEST_VAR", "injected")),
            line -> { });

        assertThat(result.output()).contains("injected");
    }

    @Test
    void killsProcessOnTimeout() {
        CommandSpec slow = (WINDOWS
            ? CommandSpec.of(Path.of("."), "cmd.exe", "/c", "ping -n 6 127.0.0.1 >nul")
            : CommandSpec.of(Path.of("."), "sh", "-c", "sleep 5"))
            .withTimeout(Duration.ofSeconds(1));

        long start = System.nanoTime();
        CommandResult result = runner.run(slow, line -> { });

        assertThat(result.timedOut()).isTrue();
        assertThat(result.success()).isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(15));
    }

    @Test
    void rejectsEmptyArgv() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> new CommandSpec(List.of(), Path.of("."), Map.of(), Duration.ofSeconds(1)))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=ProcessCommandRunnerTest`
Expected: 编译失败

- [ ] **Step 3: 写类型**

`OutputSink.java`：

```java
package com.local.cicd.exec;

@FunctionalInterface
public interface OutputSink {
    void accept(String line);
}
```

`CommandSpec.java`：

```java
package com.local.cicd.exec;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

public record CommandSpec(List<String> argv, Path workDir, Map<String, String> env,
                          Duration timeout) {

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

    public static CommandSpec of(Path workDir, String... argv) {
        return new CommandSpec(List.of(argv), workDir, Map.of(), Duration.ofMinutes(10));
    }

    public CommandSpec withTimeout(Duration value) {
        return new CommandSpec(argv, workDir, env, value);
    }

    public CommandSpec withEnv(Map<String, String> extra) {
        java.util.Map<String, String> merged = new java.util.HashMap<>(env);
        merged.putAll(extra);
        return new CommandSpec(argv, workDir, merged, timeout);
    }
}
```

`CommandResult.java`：

```java
package com.local.cicd.exec;

import java.time.Duration;

public record CommandResult(int exitCode, boolean timedOut, Duration duration, String output) {

    public boolean success() {
        return exitCode == 0 && !timedOut;
    }
}
```

`CommandRunner.java`：

```java
package com.local.cicd.exec;

public interface CommandRunner {
    CommandResult run(CommandSpec spec, OutputSink sink);
}
```

- [ ] **Step 4: 写实现**

```java
package com.local.cicd.exec;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    @Override
    public CommandResult run(CommandSpec spec, OutputSink sink) {
        Instant start = Instant.now();
        StringBuilder captured = new StringBuilder();

        ProcessBuilder builder = new ProcessBuilder(spec.argv());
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

        try {
            Process process = builder.start();

            Thread reader = new Thread(() -> pump(process, sink, captured),
                "cmd-output-" + process.pid());
            reader.setDaemon(true);
            reader.start();

            boolean finished = process.waitFor(spec.timeout().toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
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
            throw new CommandExecutionException("命令启动失败: " + String.join(" ", spec.argv()), e);
        }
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
            if (!process.waitFor(GRACEFUL_KILL_WAIT.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS)) {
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

`CommandExecutionException.java`：

```java
package com.local.cicd.exec;

public class CommandExecutionException extends RuntimeException {
    public CommandExecutionException(String message, Throwable cause) {
        super(message, cause);
    }
}
```

注意：`flushLine` 遇到 `\r\n` 会先 flush 一次、再遇到 `\n` 时 line 为空直接返回，因此不会产生空行；Maven 的 `\r` 进度输出会被拆成多行，这是可接受的退化。

**实现修订（M2 Task 1 评审后）：** 上面的示例是初版，落地时已加固为：

- 超时后先快照 `descendants()`，再 `destroy()` → 5 秒 → 对**快照**逐个 `destroyForcibly()` → `destroyForcibly()`；最后用**有界** `waitFor(10s)`，仍存活则 `exitCode=-1` + `timedOut=true`（绝不无界等待）
- `InterruptedException` 单独捕获并恢复中断位，消息为"命令被中断"，不与启动失败混用
- `CommandSpec.describe()` 负责脱敏：`--password` 后的值、`http.extraHeader=`/`token`/`password`/`secret` 的 `=` 后内容、URL 里的 userinfo，全部替换为 `***`；异常消息只用 `describe()`
- 输出捕获用线程安全的 `Capture`（内部同步 + `truncated` 标志），reader 有界 join 也不会读到撕裂字符串
- `redirectInput(DISCARD)`，避免子进程读 stdin 卡死
- 测试覆盖：超时后子进程不得产生标记文件、白名单变量不可被覆盖、`\r\n` 不产生空行

- [ ] **Step 5: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=ProcessCommandRunnerTest`
Expected: PASS（5 个用例）

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/java/com/local/cicd/exec backend/src/test/java/com/local/cicd/exec/ProcessCommandRunnerTest.java
git commit -m "feat: 跨平台命令执行层（超时/输出流/进程树终止）"
```

---

### Task 2: 工具路径解析

**Files:**
- Create: `backend/src/main/java/com/local/cicd/exec/ToolProperties.java`
- Create: `backend/src/main/java/com/local/cicd/exec/CommandResolver.java`
- Test: `backend/src/test/java/com/local/cicd/exec/CommandResolverTest.java`

**Interfaces:**
- Produces:
  - `ToolProperties(String git, String mvn, String docker)` 绑定 `cicd.tools.*`，全部可空
  - `CommandResolver.git() : String`、`mvn() : String`、`docker() : String`（配置了绝对路径优先，否则按平台给默认名）

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.exec;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CommandResolverTest {

    private static final boolean WINDOWS =
        System.getProperty("os.name").toLowerCase().contains("win");

    @Test
    void usesPlatformDefaultsWhenNotConfigured() {
        CommandResolver resolver = new CommandResolver(new ToolProperties(null, null, null));

        assertThat(resolver.git()).isEqualTo("git");
        assertThat(resolver.docker()).isEqualTo("docker");
        assertThat(resolver.mvn()).isEqualTo(WINDOWS ? "mvn.cmd" : "mvn");
    }

    @Test
    void configuredPathWins() {
        CommandResolver resolver = new CommandResolver(new ToolProperties(
            "C:/tools/git.exe", "C:/tools/mvn.cmd", "C:/tools/docker.exe"));

        assertThat(resolver.git()).isEqualTo("C:/tools/git.exe");
        assertThat(resolver.mvn()).isEqualTo("C:/tools/mvn.cmd");
        assertThat(resolver.docker()).isEqualTo("C:/tools/docker.exe");
    }

    @Test
    void blankConfigurationFallsBack() {
        CommandResolver resolver = new CommandResolver(new ToolProperties("  ", null, ""));

        assertThat(resolver.git()).isEqualTo("git");
        assertThat(resolver.docker()).isEqualTo("docker");
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=CommandResolverTest`
Expected: 编译失败

- [ ] **Step 3: 写实现**

```java
package com.local.cicd.exec;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "cicd.tools")
public record ToolProperties(String git, String mvn, String docker) {
}
```

```java
package com.local.cicd.exec;

import org.springframework.stereotype.Component;

@Component
public class CommandResolver {

    private final ToolProperties tools;

    public CommandResolver(ToolProperties tools) {
        this.tools = tools;
    }

    public String git() {
        return pick(tools.git(), "git");
    }

    public String mvn() {
        return pick(tools.mvn(), isWindows() ? "mvn.cmd" : "mvn");
    }

    public String docker() {
        return pick(tools.docker(), "docker");
    }

    private static String pick(String configured, String fallback) {
        return configured == null || configured.isBlank() ? fallback : configured.trim();
    }

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase().contains("win");
    }
}
```

- [ ] **Step 4: 在 `application.yml` 补默认空配置与说明**

```yaml
cicd:
  home: ${CICD_HOME:./data}
  secret-key: ${CICD_SECRET_KEY:}
  tools:
    git: ${CICD_TOOLS_GIT:}
    mvn: ${CICD_TOOLS_MVN:}
    docker: ${CICD_TOOLS_DOCKER:}
```

本机 `mvn` 不在 PATH 时必须设置 `CICD_TOOLS_MVN`，否则 M3 的构建阶段会报"命令启动失败"。

- [ ] **Step 5: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=CommandResolverTest`
Expected: PASS（3 个用例）

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/java/com/local/cicd/exec backend/src/main/resources/application.yml backend/src/test/java/com/local/cicd/exec/CommandResolverTest.java
git commit -m "feat: 可执行文件路径解析与覆盖配置"
```

---

### Task 3: Maven 版本解析

**Files:**
- Create: `backend/src/main/java/com/local/cicd/git/PomVersionException.java`
- Create: `backend/src/main/java/com/local/cicd/git/PomVersionReader.java`
- Test: `backend/src/test/java/com/local/cicd/git/PomVersionReaderTest.java`
- Test resources: `backend/src/test/resources/pom/single.xml`、`inherited.xml`、`revision.xml`

**Interfaces:**
- Produces:
  - `PomVersionReader.read(Path pomFile) : String`
  - `PomVersionReader.parse(String xml) : String`（无文件依赖，供测试）
  - 无法确定版本时抛 `PomVersionException`

- [ ] **Step 1: 写测试夹具**

`src/test/resources/pom/single.xml`：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>com.local</groupId>
  <artifactId>single</artifactId>
  <version>1.2.0</version>
</project>
```

`src/test/resources/pom/inherited.xml`：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <parent>
    <groupId>com.local</groupId>
    <artifactId>parent</artifactId>
    <version>2.5.1</version>
  </parent>
  <artifactId>child</artifactId>
</project>
```

`src/test/resources/pom/revision.xml`：

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>com.local</groupId>
  <artifactId>rev</artifactId>
  <version>${revision}</version>
  <properties>
    <revision>3.0.0-SNAPSHOT</revision>
  </properties>
</project>
```

- [ ] **Step 2: 写失败测试**

```java
package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class PomVersionReaderTest {

    private final PomVersionReader reader = new PomVersionReader();

    private String fixture(String name) {
        return Path.of("src/test/resources/pom/" + name).toString();
    }

    @Test
    void readsDirectVersion() {
        assertThat(reader.read(Path.of(fixture("single.xml")))).isEqualTo("1.2.0");
    }

    @Test
    void fallsBackToParentVersion() {
        assertThat(reader.read(Path.of(fixture("inherited.xml")))).isEqualTo("2.5.1");
    }

    @Test
    void interpolatesProperties() {
        assertThat(reader.read(Path.of(fixture("revision.xml")))).isEqualTo("3.0.0-SNAPSHOT");
    }

    @Test
    void failsOnUnresolvablePlaceholder() {
        assertThatThrownBy(() -> reader.parse("""
            <project><version>${missing}</version></project>
            """))
            .isInstanceOf(PomVersionException.class)
            .hasMessageContaining("missing");
    }

    @Test
    void failsWhenNoVersionAnywhere() {
        assertThatThrownBy(() -> reader.parse("""
            <project><artifactId>x</artifactId></project>
            """))
            .isInstanceOf(PomVersionException.class);
    }
}
```

- [ ] **Step 3: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=PomVersionReaderTest`
Expected: 编译失败

- [ ] **Step 4: 写实现**

```java
package com.local.cicd.git;

public class PomVersionException extends RuntimeException {
    public PomVersionException(String message) {
        super(message);
    }

    public PomVersionException(String message, Throwable cause) {
        super(message, cause);
    }
}
```

```java
package com.local.cicd.git;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

@Component
public class PomVersionReader {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}]+)}");
    private static final int MAX_DEPTH = 10;

    public String read(Path pomFile) {
        if (!Files.isRegularFile(pomFile)) {
            throw new PomVersionException("pom.xml 不存在: " + pomFile);
        }
        try {
            return parse(Files.readString(pomFile, StandardCharsets.UTF_8));
        } catch (PomVersionException e) {
            throw e;
        } catch (Exception e) {
            throw new PomVersionException("读取 pom 失败: " + pomFile, e);
        }
    }

    public String parse(String xml) {
        Element project = root(xml);
        String raw = directText(project, "version");
        if (raw == null) {
            Element parent = directChild(project, "parent");
            raw = parent == null ? null : directText(parent, "version");
        }
        if (raw == null) {
            throw new PomVersionException("pom 中没有 version，也没有可继承的 parent version");
        }
        return interpolate(raw, properties(project));
    }

    private static String interpolate(String raw, Map<String, String> properties) {
        String value = raw;
        for (int depth = 0; depth < MAX_DEPTH && value.contains("${"); depth++) {
            Matcher matcher = PLACEHOLDER.matcher(value);
            StringBuilder out = new StringBuilder();
            boolean replaced = false;
            while (matcher.find()) {
                String key = matcher.group(1);
                String replacement = properties.get(key);
                if (replacement == null) {
                    throw new PomVersionException("无法解析版本占位符: " + key);
                }
                matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
                replaced = true;
            }
            matcher.appendTail(out);
            value = out.toString();
            if (!replaced) {
                break;
            }
        }
        if (value.contains("${")) {
            throw new PomVersionException("版本占位符无法解析: " + value);
        }
        return value.trim();
    }

    private static Map<String, String> properties(Element project) {
        Map<String, String> map = new HashMap<>();
        Element props = directChild(project, "properties");
        if (props == null) {
            return map;
        }
        NodeList children = props.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE) {
                map.put(node.getNodeName(), node.getTextContent().trim());
            }
        }
        return map;
    }

    private static Element root(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            Document document = factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            return document.getDocumentElement();
        } catch (Exception e) {
            throw new PomVersionException("pom XML 解析失败", e);
        }
    }

    private static Element directChild(Element parent, String name) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE && name.equals(node.getNodeName())) {
                return (Element) node;
            }
        }
        return null;
    }

    private static String directText(Element parent, String name) {
        Element child = directChild(parent, name);
        return child == null ? null : child.getTextContent().trim();
    }
}
```

- [ ] **Step 5: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=PomVersionReaderTest`
Expected: PASS（5 个用例）

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/java/com/local/cicd/git backend/src/test/java/com/local/cicd/git/PomVersionReaderTest.java backend/src/test/resources/pom
git commit -m "feat: pom 版本解析（父链继承与 properties 插值）"
```

---

### Task 4: tag 名与序号

**Files:**
- Create: `backend/src/main/java/com/local/cicd/git/TagNameGenerator.java`
- Create: `backend/src/main/java/com/local/cicd/git/TagSequenceId.java`
- Create: `backend/src/main/java/com/local/cicd/git/TagSequence.java`
- Create: `backend/src/main/java/com/local/cicd/git/TagSequenceRepository.java`
- Create: `backend/src/main/java/com/local/cicd/git/TagSequenceStore.java`
- Test: `backend/src/test/java/com/local/cicd/git/TagNameGeneratorTest.java`
- Test: `backend/src/test/java/com/local/cicd/git/TagSequenceStoreIT.java`

**Interfaces:**
- Produces:
  - `TagNameGenerator.tag(String pomVersion, LocalDate day, int seq) : String`
  - `TagSequenceStore.nextSeq(long projectId, String pomVersion, String day) : int`（事务内原子自增，day 为 `yyMMdd`）
  - 序号作用域：项目 + pom 版本 + 当天

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class TagNameGeneratorTest {

    private final LocalDate day = LocalDate.of(2026, 12, 1);

    @Test
    void padsSequenceToTwoDigits() {
        assertThat(TagNameGenerator.tag("1.2.0", day, 1)).isEqualTo("v1.2.0-261201-01");
        assertThat(TagNameGenerator.tag("1.2.0", day, 12)).isEqualTo("v1.2.0-261201-12");
    }

    @Test
    void doesNotTruncateSequenceOver99() {
        assertThat(TagNameGenerator.tag("1.2.0", day, 100)).isEqualTo("v1.2.0-261201-100");
    }

    @Test
    void keepsSnapshotQualifier() {
        assertThat(TagNameGenerator.tag("3.0.0-SNAPSHOT", day, 3))
            .isEqualTo("v3.0.0-SNAPSHOT-261201-03");
    }
}
```

```java
package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class TagSequenceStoreIT extends AbstractIntegrationTest {

    @Autowired
    TagSequenceStore store;

    @Autowired
    ProjectRepository projects;

    private long project(String slug) {
        Project p = new Project();
        p.setName(slug);
        p.setSlug(slug);
        p.setRepoUrl("https://example.com/" + slug + ".git");
        return projects.save(p).getId();
    }

    @Test
    void incrementsWithinSameDayAndVersion() {
        long id = project("seq-a");

        assertThat(store.nextSeq(id, "1.0.0", "261201")).isEqualTo(1);
        assertThat(store.nextSeq(id, "1.0.0", "261201")).isEqualTo(2);
        assertThat(store.nextSeq(id, "1.0.0", "261201")).isEqualTo(3);
    }

    @Test
    void isolatesByDayAndVersionAndProject() {
        long a = project("seq-b");
        long b = project("seq-c");

        assertThat(store.nextSeq(a, "1.0.0", "261201")).isEqualTo(1);
        assertThat(store.nextSeq(a, "1.0.0", "261202")).isEqualTo(1);
        assertThat(store.nextSeq(a, "2.0.0", "261201")).isEqualTo(1);
        assertThat(store.nextSeq(b, "1.0.0", "261201")).isEqualTo(1);
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=TagNameGeneratorTest,TagSequenceStoreIT`
Expected: 编译失败

- [ ] **Step 3: 写实现**

```java
package com.local.cicd.git;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class TagNameGenerator {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyMMdd", Locale.ROOT);

    private TagNameGenerator() {
    }

    public static String tag(String pomVersion, LocalDate day, int seq) {
        return "v" + pomVersion + "-" + DAY.format(day) + "-"
            + String.format(Locale.ROOT, "%02d", seq);
    }
}
```

```java
package com.local.cicd.git;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Embeddable
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class TagSequenceId implements Serializable {

    @Column(name = "project_id")
    private Long projectId;

    @Column(name = "pom_version")
    private String pomVersion;

    @Column(name = "seq_day")
    private String seqDay;
}
```

```java
package com.local.cicd.git;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "tag_sequence")
@Getter
@Setter
@NoArgsConstructor
public class TagSequence {

    @EmbeddedId
    private TagSequenceId id;

    @Column(name = "last_seq", nullable = false)
    private int lastSeq;
}
```

```java
package com.local.cicd.git;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TagSequenceRepository extends JpaRepository<TagSequence, TagSequenceId> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from TagSequence t where t.id = :id")
    Optional<TagSequence> findForUpdate(@Param("id") TagSequenceId id);
}
```

```java
package com.local.cicd.git;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class TagSequenceStore {

    private final TagSequenceRepository repository;
    private final TransactionTemplate requiresNew;

    public TagSequenceStore(TagSequenceRepository repository,
                            PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public int nextSeq(long projectId, String pomVersion, String day) {
        if (pomVersion == null || pomVersion.isBlank()) {
            throw new IllegalArgumentException("pomVersion 不能为空");
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Integer seq = requiresNew.execute(status -> bump(projectId, pomVersion, day));
                if (seq != null) {
                    return seq;
                }
            } catch (DuplicateKeyException e) {
                // 另一个事务抢先插入了同一主键，重试一次即可读到它
            }
        }
        throw new IllegalStateException(
            "tag 序号分配失败（重试后仍冲突）: " + projectId + "/" + pomVersion + "/" + day);
    }

    private Integer bump(long projectId, String pomVersion, String day) {
        TagSequenceId id = new TagSequenceId(projectId, pomVersion, day);
        return repository.findForUpdate(id)
            .map(existing -> {
                int next = existing.getLastSeq() + 1;
                existing.setLastSeq(next);
                return next;
            })
            .orElseGet(() -> {
                TagSequence created = new TagSequence();
                created.setId(id);
                created.setLastSeq(1);
                repository.saveAndFlush(created);
                return 1;
            });
    }
}
```

每一步的整段逻辑都在 `REQUIRES_NEW` 里，提交即释放锁。**不要**在外层先 `findForUpdate` 再开内层事务：MySQL 8 默认 RR 下，未命中的 `SELECT ... FOR UPDATE` 会加间隙锁，`REQUIRES_NEW` 只是挂起外层事务、锁不释放，内层 INSERT 会与自己的间隙锁冲突，卡满 `innodb_lock_wait_timeout`。H2 不模拟间隙锁，测试永远是绿的，这个坑只能在真库上暴露。

只捕获 `DuplicateKeyException`（重复主键），不要吞 `DataIntegrityViolationException`（外键/NOT NULL 需要带 cause 暴露）。bash
git add backend/src/main/java/com/local/cicd/git backend/src/test/java/com/local/cicd/git/TagNameGeneratorTest.java backend/src/test/java/com/local/cicd/git/TagSequenceStoreIT.java
git commit -m "feat: tag 名生成与按日序号原子自增"
```

---

### Task 5: 凭据与 git 工作区

**Files:**
- Create: `backend/src/main/java/com/local/cicd/git/GitException.java`
- Create: `backend/src/main/java/com/local/cicd/git/GitAuth.java`
- Create: `backend/src/main/java/com/local/cicd/git/CloneResult.java`
- Create: `backend/src/main/java/com/local/cicd/git/GitService.java`
- Create: `backend/src/test/java/com/local/cicd/support/GitFixture.java`
- Test: `backend/src/test/java/com/local/cicd/git/GitServiceTest.java`

**Interfaces:**
- Produces:
  - `GitAuth(CredentialType type, String username, String secret)` + `GitAuth.none()` + `present()`
  - `CloneResult(Path workspace, String commitSha, String commitSubject, String pomVersion)`
  - `GitService.prepareWorkspace(long buildNo, String slug, String repoUrl, String ref, String modulePath, GitAuth auth) : CloneResult`
  - `GitService.identity(Path workspace) : Path`（测试用，返回内容不变）
  - 工作区路径 `{CICD_HOME}/workspaces/{slug}/{buildNo}`，镜像路径 `{CICD_HOME}/repos/{slug}.git`

- [ ] **Step 1: 写 git 夹具**

```java
package com.local.cicd.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class GitFixture implements AutoCloseable {

    public final Path root;
    public final Path remote;
    public final Path seed;

    private GitFixture(Path root) {
        this.root = root;
        this.remote = root.resolve("remote.git");
        this.seed = root.resolve("seed");
    }

    public static GitFixture create(String pomVersion) throws IOException, InterruptedException {
        GitFixture fixture = new GitFixture(Files.createTempDirectory("cicd-git-"));
        fixture.exec(fixture.root, "git", "init", "--bare", fixture.remote.toString());
        fixture.exec(fixture.root, "git", "init", fixture.seed.toString());
        fixture.exec(fixture.seed, "git", "symbolic-ref", "HEAD", "refs/heads/main");
        Files.writeString(fixture.seed.resolve("pom.xml"), """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>com.local</groupId>
              <artifactId>fixture</artifactId>
              <version>%s</version>
            </project>
            """.formatted(pomVersion), StandardCharsets.UTF_8);
        fixture.exec(fixture.seed, "git", "add", ".");
        fixture.exec(fixture.seed, "git", "-c", "user.name=fixture",
            "-c", "user.email=fixture@local", "commit", "-m", "init fixture");
        fixture.exec(fixture.seed, "git", "remote", "add", "origin", fixture.remote.toString());
        fixture.exec(fixture.seed, "git", "push", "-u", "origin", "main");
        return fixture;
    }

    public String headSha() throws IOException, InterruptedException {
        return exec(seed, "git", "rev-parse", "HEAD").trim();
    }

    private String exec(Path workDir, String... argv) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(List.of(argv));
        builder.directory(workDir.toFile());
        builder.redirectErrorStream(true);
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = process.waitFor();
        if (code != 0) {
            throw new IllegalStateException("git 失败(" + code + "): " + String.join(" ", argv)
                + "\n" + output);
        }
        return output;
    }

    @Override
    public void close() throws IOException {
        try (var paths = Files.walk(root)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 临时目录清理失败不影响测试结论
                }
            });
        }
    }
}
```

- [ ] **Step 2: 写失败测试**

```java
package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.support.GitFixture;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class GitServiceTest {

    private static final String KEY = "Y2ljZC10ZXN0LWtleS0wMTIzNDU2Nzg5YWJjZGVmZ2g=";

    private GitService service(Path home) {
        return new GitService(
            new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, null)),
            new PomVersionReader(),
            new CicdProperties(home.toString(), KEY));
    }

    @Test
    void clonesByBranchAndReadsPomVersion() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.4.2")) {
            Path home = Files.createTempDirectory("cicd-home-");
            GitService git = service(home);

            CloneResult result = git.prepareWorkspace(
                1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());

            assertThat(result.commitSha()).isEqualTo(fixture.headSha());
            assertThat(result.commitSubject()).isEqualTo("init fixture");
            assertThat(result.pomVersion()).isEqualTo("1.4.2");
            assertThat(Files.isRegularFile(result.workspace().resolve("pom.xml"))).isTrue();
            assertThat(result.workspace().toString()).contains("workspaces");
        }
    }

    @Test
    void reusesMirrorAndClonesSecondBuild() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            Path home = Files.createTempDirectory("cicd-home-");
            GitService git = service(home);

            git.prepareWorkspace(1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());

            Files.writeString(fixture.seed.resolve("marker.txt"), "second");
            new ProcessBuilder("git", "add", ".").directory(fixture.seed.toFile()).start().waitFor();
            new ProcessBuilder("git", "-c", "user.name=f", "-c", "user.email=f@l",
                "commit", "-m", "second").directory(fixture.seed.toFile()).start().waitFor();
            new ProcessBuilder("git", "push").directory(fixture.seed.toFile()).start().waitFor();

            CloneResult second = git.prepareWorkspace(
                2L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());

            assertThat(second.workspace().resolve("marker.txt")).exists();
            assertThat(Files.isDirectory(home.resolve("repos/demo.git"))).isTrue();
        }
    }

    @Test
    void fallsBackToMasterWhenMainMissing() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            new ProcessBuilder("git", "branch", "master")
                .directory(fixture.seed.toFile()).start().waitFor();
            new ProcessBuilder("git", "push", "origin", "master")
                .directory(fixture.seed.toFile()).start().waitFor();
            new ProcessBuilder("git", "branch", "-D", "main")
                .directory(fixture.seed.toFile()).start().waitFor();
            new ProcessBuilder("git", "push", "origin", "--delete", "main")
                .directory(fixture.seed.toFile()).start().waitFor();

            Path home = Files.createTempDirectory("cicd-home-");
            // ref 为 null 才走默认分支回落：main 不存在时用 master
            CloneResult result = service(home).prepareWorkspace(
                1L, "demo", fixture.remote.toString(), null, null, GitAuth.none());

            assertThat(result.pomVersion()).isEqualTo("1.0.0");
        }
    }

    @Test
    void explicitMissingBranchFailsInsteadOfFallingBack() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            Path home = Files.createTempDirectory("cicd-home-");
            GitService git = service(home);

            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                    git.prepareWorkspace(1L, "demo", fixture.remote.toString(),
                        "develop", null, GitAuth.none()))
                .isInstanceOf(GitException.class)
                .hasMessageContaining("origin/develop");
        }
    }

    @Test
    void cleansPreviousWorkspaceForSameBuildNumber() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            Path home = Files.createTempDirectory("cicd-home-");
            GitService git = service(home);

            CloneResult first = git.prepareWorkspace(
                1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());
            Files.writeString(first.workspace().resolve("stale.txt"), "stale");

            git.prepareWorkspace(1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());

            assertThat(first.workspace().resolve("stale.txt")).doesNotExist();
        }
    }
}
```

- [ ] **Step 3: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=GitServiceTest`
Expected: 编译失败

- [ ] **Step 4: 写类型**

`GitException.java`：

```java
package com.local.cicd.git;

public class GitException extends RuntimeException {
    public GitException(String message) {
        super(message);
    }

    public GitException(String message, Throwable cause) {
        super(message, cause);
    }
}
```

`GitAuth.java`：

```java
package com.local.cicd.git;

import com.local.cicd.registry.CredentialType;

public record GitAuth(CredentialType type, String username, String secret) {

    public static GitAuth none() {
        return new GitAuth(null, null, null);
    }

    public boolean present() {
        return secret != null && !secret.isBlank();
    }
}
```

`CloneResult.java`：

```java
package com.local.cicd.git;

import java.nio.file.Path;

public record CloneResult(Path workspace, String commitSha, String commitSubject,
                          String pomVersion) {
}
```

- [ ] **Step 5: 写 GitService**

```java
package com.local.cicd.git;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.common.PathGuard;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandRunner;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.registry.CredentialType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class GitService {

    private static final Duration CLONE_TIMEOUT = Duration.ofMinutes(10);
    private static final List<String> BRANCH_FALLBACKS = List.of("main", "master");

    private final CommandRunner runner;
    private final CommandResolver resolver;
    private final PomVersionReader pomVersionReader;
    private final Path home;

    public GitService(CommandRunner runner, CommandResolver resolver,
                      PomVersionReader pomVersionReader, CicdProperties properties) {
        this.runner = runner;
        this.resolver = resolver;
        this.pomVersionReader = pomVersionReader;
        this.home = Path.of(properties.home()).toAbsolutePath().normalize();
    }

    public CloneResult prepareWorkspace(long buildNo, String slug, String repoUrl,
                                        String ref, String modulePath, GitAuth auth) {
        Path mirror = ensureMirror(slug, repoUrl, auth);

        Path workspace = PathGuard.resolveInside(
            home.resolve("workspaces").resolve(slug), String.valueOf(buildNo));
        deleteRecursively(workspace);
        createDirectories(workspace);

        exec(CommandSpec.of(workspace,
            resolver.git(), "clone", "--shared", mirror.toString(), workspace.toString())
            .withTimeout(CLONE_TIMEOUT), "clone 工作区失败");

        exec(CommandSpec.of(workspace,
            resolver.git(), "-C", workspace.toString(), "remote", "set-url", "origin", repoUrl)
            .withTimeout(CLONE_TIMEOUT), "重设 origin 失败");

        checkout(workspace, ref);
        String sha = output(workspace, "rev-parse", "HEAD");
        String subject = output(workspace, "log", "-1", "--pretty=%s");

        Path pom = modulePath == null || modulePath.isBlank()
            ? workspace.resolve("pom.xml")
            : workspace.resolve(modulePath).resolve("pom.xml");

        return new CloneResult(workspace, sha, subject, pomVersionReader.read(pom));
    }

    public Path identity(Path workspace) {
        return workspace;
    }

    private Path ensureMirror(String slug, String repoUrl, GitAuth auth) {
        Path mirror = home.resolve("repos").resolve(slug + ".git");
        if (Files.isDirectory(mirror)) {
            exec(gitSpec(mirror, auth, "fetch", "--prune", "--tags", "origin"),
                "更新镜像仓库失败: " + slug);
            return mirror;
        }
        createDirectories(mirror.getParent());
        exec(gitSpec(home, auth, "clone", "--mirror", repoUrl, mirror.toString()),
            "镜像仓库克隆失败: " + repoUrl);
        return mirror;
    }

    private void checkout(Path workspace, String ref) {
        if (ref != null && ref.matches("[0-9a-fA-F]{7,40}")) {
            exec(CommandSpec.of(workspace, resolver.git(), "-C", workspace.toString(),
                "checkout", "--detach", ref).withTimeout(CLONE_TIMEOUT), "checkout 失败: " + ref);
            return;
        }
        // 显式 ref 不回落：用户写了 develop，远端没有就必须失败，不能静默构建 main
        List<String> candidates = new ArrayList<>();
        if (ref != null && !ref.isBlank()) {
            candidates.add("origin/" + ref);
            candidates.add(ref);
        } else {
            BRANCH_FALLBACKS.forEach(b -> candidates.add("origin/" + b));
        }

        GitException last = null;
        for (String candidate : candidates) {
            try {
                exec(CommandSpec.of(workspace, resolver.git(), "-C", workspace.toString(),
                        "checkout", "--detach", candidate).withTimeout(CLONE_TIMEOUT),
                    "checkout 失败: " + candidate);
                return;
            } catch (GitException e) {
                last = e;
            }
        }
        throw new GitException("找不到可用的分支引用，尝试过: " + candidates, last);
    }

    private CommandSpec gitSpec(Path workDir, GitAuth auth, String... args) {
        List<String> argv = new ArrayList<>();
        argv.add(resolver.git());
        argv.addAll(authArgs(auth));
        argv.addAll(List.of(args));
        return new CommandSpec(argv, workDir, java.util.Map.of(), CLONE_TIMEOUT);
    }

    static List<String> authArgs(GitAuth auth) {
        if (auth == null || !auth.present() || auth.type() != CredentialType.HTTPS_TOKEN) {
            return List.of();
        }
        String user = auth.username() == null ? "git" : auth.username();
        String token = Base64.getEncoder()
            .encodeToString((user + ":" + auth.secret()).getBytes(StandardCharsets.UTF_8));
        return List.of("-c", "http.extraHeader=Authorization: Basic " + token);
    }

    private void exec(CommandSpec spec, String failureMessage) {
        CommandResult result = runner.run(spec, line -> { });
        if (!result.success()) {
            String detail = result.timedOut() ? "命令超时" : "退出码 " + result.exitCode();
            throw new GitException(failureMessage + " (" + detail + ")\n" + result.output());
        }
    }

    private String output(Path workDir, String... args) {
        CommandResult result = runner.run(
            CommandSpec.of(workDir, resolver.git(), "-C", workDir.toString(), args[0],
                java.util.Arrays.copyOfRange(args, 1, args.length)), line -> { });
        if (!result.success()) {
            throw new GitException("git " + args[0] + " 失败\n" + result.output());
        }
        return result.output().trim();
    }

    private static void deleteRecursively(Path path) {
        if (!Files.exists(path)) {
            return;
        }
        try (var paths = Files.walk(path)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    throw new GitException("清理工作区失败: " + p, e);
                }
            });
        } catch (IOException e) {
            throw new GitException("清理工作区失败: " + path, e);
        }
    }

    private static void createDirectories(Path path) {
        try {
            Files.createDirectories(path);
        } catch (IOException e) {
            throw new GitException("创建目录失败: " + path, e);
        }
    }
}
```

`exec(...)` 的第二个参数 `Duration ignored` 是多余参数，实现时删掉该参数并同步调用处：`exec(spec, "message")`。

SSH 凭据本阶段只做参数透传，不落 key 文件（M3 接入构建时才需要写临时 key）。`authArgs` 对显式 token 使用 `http.extraHeader`，同机进程可见凭据，这是 M1 设计稿已记录的取舍。

- [ ] **Step 6: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=GitServiceTest`
Expected: PASS（4 个用例）

若 `fallsBackToMasterWhenMainMissing` 因裸仓库 HEAD 仍指向 main 而失败，在夹具里再对 `remote.git` 执行一次 `git symbolic-ref HEAD refs/heads/master`，然后重试。

- [ ] **Step 7: Commit**

```bash
git add backend/src/main/java/com/local/cicd/git backend/src/test/java/com/local/cicd/git/GitServiceTest.java backend/src/test/java/com/local/cicd/support/GitFixture.java
git commit -m "feat: git 镜像缓存与工作区克隆"
```

---

### Task 6: tag 创建与推送

**Files:**
- Modify: `backend/src/main/java/com/local/cicd/git/GitService.java`
- Create: `backend/src/main/java/com/local/cicd/git/PushStatus.java`
- Create: `backend/src/main/java/com/local/cicd/git/TagOutcome.java`
- Test: `backend/src/test/java/com/local/cicd/git/GitTagTest.java`

**Interfaces:**
- Produces:
  - `GitService.createAnnotatedTag(Path workspace, String tag, String message)`
  - `GitService.pushTag(Path workspace, String tag, GitAuth auth) : PushStatus`
  - `GitService.listTags(Path workspace) : List<String>`
  - `PushStatus { PUSHED, SKIPPED, FAILED }`，`TagOutcome(String tag, PushStatus status, String message)`

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.support.GitFixture;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class GitTagTest {

    private static final String KEY = "Y2ljZC10ZXN0LWtleS0wMTIzNDU2Nzg5YWJjZGVmZ2g=";

    private GitService service(Path home) {
        return new GitService(new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, null)),
            new PomVersionReader(), new CicdProperties(home.toString(), KEY));
    }

    @Test
    void createsAnnotatedTagAndPushesToRemote() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            GitService git = service(Files.createTempDirectory("cicd-home-"));
            CloneResult clone = git.prepareWorkspace(
                1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());

            git.createAnnotatedTag(clone.workspace(), "v1.0.0-261201-01", "build #1");

            assertThat(git.listTags(clone.workspace())).contains("v1.0.0-261201-01");
            assertThat(git.pushTag(clone.workspace(), "v1.0.0-261201-01", GitAuth.none()))
                .isEqualTo(PushStatus.PUSHED);

            String remoteTags = new String(new ProcessBuilder(
                "git", "--git-dir", fixture.remote.toString(), "tag", "-l")
                .start().getInputStream().readAllBytes());
            assertThat(remoteTags).contains("v1.0.0-261201-01");
        }
    }

    @Test
    void failsWhenTagAlreadyExists() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            GitService git = service(Files.createTempDirectory("cicd-home-"));
            CloneResult clone = git.prepareWorkspace(
                1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());

            git.createAnnotatedTag(clone.workspace(), "v1.0.0-261201-01", "first");

            assertThatThrownBy(() -> git.createAnnotatedTag(
                clone.workspace(), "v1.0.0-261201-01", "second"))
                .isInstanceOf(GitException.class);
        }
    }

    @Test
    void reportsFailedPushWithoutThrowing() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            GitService git = service(Files.createTempDirectory("cicd-home-"));
            CloneResult clone = git.prepareWorkspace(
                1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());
            git.createAnnotatedTag(clone.workspace(), "v9.9.9-261201-01", "local-only");

            GitService brokenRemote = service(Files.createTempDirectory("cicd-home-"));
            CloneResult other = brokenRemote.prepareWorkspace(
                1L, "demo2", fixture.remote.toString(), "main", null, GitAuth.none());
            brokenRemote.createAnnotatedTag(other.workspace(), "v9.9.9-261201-01", "x");
            new ProcessBuilder("git", "-C", other.workspace().toString(),
                "remote", "set-url", "origin", fixture.root.resolve("missing.git").toString())
                .start().waitFor();

            assertThat(brokenRemote.pushTag(other.workspace(), "v9.9.9-261201-01", GitAuth.none()))
                .isEqualTo(PushStatus.FAILED);
        }
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=GitTagTest`
Expected: 编译失败，`createAnnotatedTag` 不存在

- [ ] **Step 3: 写类型与实现**

`PushStatus.java`：

```java
package com.local.cicd.git;

public enum PushStatus {
    PUSHED, SKIPPED, FAILED
}
```

`TagOutcome.java`：

```java
package com.local.cicd.git;

public record TagOutcome(String tag, PushStatus status, String message) {
}
```

`GitService` 追加：

```java
    public void createAnnotatedTag(Path workspace, String tag, String message) {
        CommandResult result = runner.run(CommandSpec.of(workspace,
            resolver.git(), "-C", workspace.toString(), "tag", "-a", tag, "-m", message),
            line -> { });
        if (!result.success()) {
            throw new GitException("创建 tag 失败: " + tag + "\n" + result.output());
        }
    }

    public PushStatus pushTag(Path workspace, String tag, GitAuth auth) {
        CommandResult result = runner.run(gitSpec(workspace, auth,
            "-C", workspace.toString(), "push", "origin", "refs/tags/" + tag), line -> { });
        return result.success() ? PushStatus.PUSHED : PushStatus.FAILED;
    }

    public java.util.List<String> listTags(Path workspace) {
        return output(workspace, "tag", "-l").lines()
            .filter(s -> !s.isBlank()).toList();
    }
```

`pushTag` 不抛异常，由调用方决定降级为 WARNING（M3 的 TagStage 依赖这个行为）。

**实现修订（Task 6 评审后）：**

- 创建 tag 的 argv 必须带 `-c user.name=cicd -c user.email=cicd@local`：annotated tag 需要 tagger 身份，干净的 CI 主机没有全局 git config，否则报 `unable to auto-detect email address`
- 新增 `pushTagWithDetails(Path, String, GitAuth) : TagOutcome`，失败时 `message` 为脱敏后的 git 输出（末 20 行、≤2000 字符），超时为 `"命令超时"`；`pushTag` 委托它并只返回状态
- 推送 argv 为 `push origin -- refs/tags/<tag>`
- 测试断言 `%(taggername)`/`%(taggeremail)` 均为 `cicd`，并验证重复 tag 不会覆盖原对象

- [ ] **Step 4: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=GitTagTest`
Expected: PASS（3 个用例）

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/local/cicd/git backend/src/test/java/com/local/cicd/git/GitTagTest.java
git commit -m "feat: 注解 tag 创建与推送（推送失败降级）"
```

---

### Task 7: 工作流验收

**Files:**
- Create: `backend/src/main/java/com/local/cicd/pipeline/ReleaseTagWorkflow.java`
- Test: `backend/src/test/java/com/local/cicd/pipeline/ReleaseTagWorkflowIT.java`

**Interfaces:**
- Consumes: `ProjectService.get`、`ProjectSettingsResolver.resolve`、`CredentialService.loadSecret`、`GitService`、`TagSequenceStore`、`TagNameGenerator`
- Produces:
  - `ReleaseTagWorkflow.run(long projectId, long buildNo, String ref) : WorkflowResult`
  - `WorkflowResult(CloneResult clone, String tag, PushStatus pushStatus, String pushMessage)`

- [ ] **Step 1: 写失败测试**

```java
package com.local.cicd.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.git.PomVersionReader;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.support.GitFixture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ReleaseTagWorkflowIT extends AbstractIntegrationTest {

    @Autowired
    ProjectService projectService;

    @Autowired
    ProjectSettingsResolver settingsResolver;

    @Autowired
    com.local.cicd.registry.CredentialService credentialService;

    @Autowired
    com.local.cicd.git.TagSequenceStore tagSequenceStore;

    @Autowired
    com.local.cicd.registry.RegistryRepository registryRepository;

    @Test
    void clonesResolvesVersionAndCreatesTag() throws Exception {
        try (GitFixture fixture = GitFixture.create("2.1.0")) {
            ReleaseTagWorkflow workflow = new ReleaseTagWorkflow(
                projectService, settingsResolver, credentialService,
                new com.local.cicd.git.GitService(new ProcessCommandRunner(),
                    new CommandResolver(new ToolProperties(null, null, null)),
                    new PomVersionReader(),
                    new com.local.cicd.common.CicdProperties(
                        java.nio.file.Files.createTempDirectory("wf-home-").toString(),
                        "Y2ljZC10ZXN0LWtleS0wMTIzNDU2Nzg5YWJjZGVmZ2g=")),
                tagSequenceStore, registryRepository);

            long id = projectService.create(new ProjectRequest(
                "Workflow Demo", fixture.remote.toString(), null, "main", null, null, null,
                false, null, null, null, null, null, null, null, null, false, null)).getId();

            var result = workflow.run(id, 1L, "main");

            assertThat(result.clone().pomVersion()).isEqualTo("2.1.0");
            assertThat(result.tag()).matches("v2\\.1\\.0-\\d{6}-01");
            assertThat(result.pushStatus()).isEqualTo(com.local.cicd.git.PushStatus.SKIPPED);

            var second = workflow.run(id, 2L, "main");
            assertThat(second.tag()).endsWith("-02");
        }
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=ReleaseTagWorkflowIT`
Expected: 编译失败

- [ ] **Step 3: 写实现**

```java
package com.local.cicd.pipeline;

import com.local.cicd.git.CloneResult;
import com.local.cicd.git.GitAuth;
import com.local.cicd.git.GitService;
import com.local.cicd.git.PushStatus;
import com.local.cicd.git.TagNameGenerator;
import com.local.cicd.git.TagSequenceStore;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.registry.CredentialService;
import com.local.cicd.registry.Registry;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.registry.RegistryView;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class ReleaseTagWorkflow {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyMMdd");

    private final ProjectService projectService;
    private final ProjectSettingsResolver settingsResolver;
    private final CredentialService credentialService;
    private final GitService gitService;
    private final TagSequenceStore tagSequenceStore;
    private final RegistryRepository registryRepository;

    public ReleaseTagWorkflow(ProjectService projectService,
                              ProjectSettingsResolver settingsResolver,
                              CredentialService credentialService,
                              GitService gitService,
                              TagSequenceStore tagSequenceStore,
                              RegistryRepository registryRepository) {
        this.projectService = projectService;
        this.settingsResolver = settingsResolver;
        this.credentialService = credentialService;
        this.gitService = gitService;
        this.tagSequenceStore = tagSequenceStore;
        this.registryRepository = registryRepository;
    }

    public WorkflowResult run(long projectId, long buildNo, String ref) {
        Project project = projectService.get(projectId);
        ResolvedProjectSettings settings = settingsResolver.resolve(project, registryView(project));
        GitAuth auth = gitAuth(project);

        CloneResult clone = gitService.prepareWorkspace(
            buildNo, project.getSlug(), project.getRepoUrl(), ref, settings.modulePath(), auth);

        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        String day = DAY.format(today);
        int seq = tagSequenceStore.nextSeq(projectId, clone.pomVersion(), day);
        String tag = TagNameGenerator.tag(clone.pomVersion(), today, seq);

        gitService.createAnnotatedTag(clone.workspace(), tag, "build #" + buildNo);

        PushStatus status = PushStatus.SKIPPED;
        String message = null;
        if (settings.tagPushEnabled()) {
            status = gitService.pushTag(clone.workspace(), tag, auth);
            if (status == PushStatus.FAILED) {
                message = "tag 推送失败，本地 tag 已创建";
            }
        }
        return new WorkflowResult(clone, tag, status, message);
    }

    private RegistryView registryView(Project project) {
        if (project.getRegistryId() == null) {
            return null;
        }
        return registryRepository.findById(project.getRegistryId())
            .map(r -> new RegistryView(r.getHost(), r.getNamespace()))
            .orElse(null);
    }

    private GitAuth gitAuth(Project project) {
        if (project.getGitCredentialId() == null) {
            return GitAuth.none();
        }
        var credential = credentialService.list().stream()
            .filter(c -> c.getId().equals(project.getGitCredentialId()))
            .findFirst()
            .orElse(null);
        if (credential == null) {
            return GitAuth.none();
        }
        return new GitAuth(credential.getType(), credential.getUsername(),
            credentialService.loadSecret(credential.getId()));
    }

    public record WorkflowResult(CloneResult clone, String tag, PushStatus pushStatus,
                                 String pushMessage) {
    }
}
```

时区常量 `Asia/Shanghai` 在 M3 应改为读取 `CICD_TAG_TIMEZONE`。本阶段先固定，避免为了可配置化引入额外绑定。

- [ ] **Step 4: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=ReleaseTagWorkflowIT`
Expected: PASS

- [ ] **Step 5: 全量回归**

Run: `cd backend && ./mvnw -q test`
Expected: 全部 PASS

- [ ] **Step 6: Commit**

```bash
git add backend/src/main/java/com/local/cicd/pipeline backend/src/test/java/com/local/cicd/pipeline
git commit -m "feat: clone→解析版本→打 tag 工作流"
```

---

## 验收清单

- [ ] 命令非零退出不抛异常，退出码与输出可读
- [ ] 超时能被终止，且不会留下子进程
- [ ] 子进程只继承白名单环境变量
- [ ] pom 版本解析覆盖：直接版本、parent 继承、`${revision}`、无版本报错
- [ ] tag 名格式 `v{pomVersion}-{yyMMdd}-{NN}`，序号按项目+版本+当天隔离
- [ ] 同一构建号重复执行会清空旧工作区
- [ ] 分支不存在时回落到 master
- [ ] tag 推送失败返回 `FAILED` 而不是抛异常
- [ ] 镜像仓库复用：第二次构建不再全量克隆
- [ ] `GIT_TERMINAL_PROMPT=0` 已注入（凭据缺失时应快速失败，不挂起）

## 本阶段的范围裁剪

- **SSH 凭据未实现**：`GitAuth` 只对 `HTTPS_TOKEN` 生效，`SSH_KEY` 会被当作无凭据处理。原因是临时 key 文件的写入、权限与清理需要绑定构建生命周期，放在 M3 的 CloneStage 里做更合适。M2 验收不覆盖 SSH。
- 时区固定 `Asia/Shanghai`，`CICD_TAG_TIMEZONE` 在 M3 接入构建时再读取。
- 本阶段不落 `build` 表，`ReleaseTagWorkflow` 只用于验收，M3 会用 `CloneStage`/`TagStage` 取代它的编排职责（`GitService` 与 `TagSequenceStore` 不动）。
