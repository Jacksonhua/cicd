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
