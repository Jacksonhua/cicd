package com.local.cicd.exec;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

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

        // 不加空格：cmd 的 echo 会把 && 前的空格一起输出，导致行变成 "hello "
        CommandResult result = runner.run(shell("echo hello&&exit 3"), lines::add);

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
    void gitTerminalPromptCannotBeOverridden() {
        CommandResult result = runner.run(
            shell(WINDOWS ? "echo %GIT_TERMINAL_PROMPT%" : "echo $GIT_TERMINAL_PROMPT")
                .withEnv(Map.of("GIT_TERMINAL_PROMPT", "1")),
            line -> { });

        assertThat(result.output().trim()).isEqualTo("0");
    }

    @Test
    void killsProcessOnTimeout(@TempDir Path tempDir) throws Exception {
        Path marker = tempDir.resolve("marker.txt");
        String command = WINDOWS
            ? "ping -n 6 127.0.0.1 >nul & echo late> \"" + marker + "\""
            : "sleep 5; echo late > '" + marker + "'";
        CommandSpec slow = shell(command).withTimeout(Duration.ofSeconds(1));

        long start = System.nanoTime();
        CommandResult result = runner.run(slow, line -> { });
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(result.timedOut()).isTrue();
        assertThat(result.success()).isFalse();
        assertThat(elapsed).isLessThan(Duration.ofSeconds(15));

        Thread.sleep(6000);
        assertThat(marker).doesNotExist();
    }

    @Test
    void killsDescendantsOnTimeout(@TempDir Path tempDir) throws Exception {
        Path marker = tempDir.resolve("marker.txt");
        CommandSpec slow;
        if (WINDOWS) {
            Path script = tempDir.resolve("child.ps1");
            Files.writeString(script,
                "Start-Sleep -Seconds 4\nSet-Content -LiteralPath '" + marker + "' -Value late\n");
            slow = CommandSpec.of(Path.of("."), "cmd.exe", "/c", "powershell",
                    "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script.toString())
                .withTimeout(Duration.ofSeconds(2));
        } else {
            slow = CommandSpec.of(Path.of("."), "sh", "-c",
                    "sh -c 'sleep 4; echo late > \"" + marker + "\"'")
                .withTimeout(Duration.ofSeconds(2));
        }

        CommandResult result = runner.run(slow, line -> { });

        assertThat(result.timedOut()).isTrue();
        Thread.sleep(6000);
        assertThat(marker).doesNotExist();
    }

    @Test
    void crlfDoesNotEmitEmptyLines() {
        List<String> lines = new ArrayList<>();

        runner.run(shell(WINDOWS ? "echo a&&echo b" : "printf 'a\\r\\nb\\r\\n'"), lines::add);

        assertThat(lines).contains("a", "b").doesNotContain("");
    }

    @Test
    void preservesRealBlankLines() {
        List<String> lines = new ArrayList<>();

        runner.run(shell(WINDOWS ? "echo a&&echo.&&echo b" : "printf 'a\\n\\nb\\n'"), lines::add);

        assertThat(lines).contains("a", "", "b");
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void executesCmdScriptWithoutShellWrapping(@TempDir Path tempDir) throws Exception {
        Path script = tempDir.resolve("hello.cmd");
        Files.write(script, List.of("@echo hello-from-cmd", "@exit /b 7"));

        CommandResult result = runner.run(
            CommandSpec.of(tempDir, script.toString()), line -> { });

        assertThat(result.exitCode()).isEqualTo(7);
        assertThat(result.output()).contains("hello-from-cmd");
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void wrapsCmdAndBatWithCmdExeButLeavesExecutablesAlone() {
        assertThat(ProcessCommandRunner.launchArgv(
            List.of("C:/tools/mvn.cmd", "-B", "-DskipTests")))
            .containsExactly("cmd.exe", "/c", "C:/tools/mvn.cmd", "-B", "-DskipTests");
        assertThat(ProcessCommandRunner.launchArgv(List.of("C:/tools/GIT.EXE", "status")))
            .containsExactly("C:/tools/GIT.EXE", "status");
    }

    @Test
    void rejectsEmptyArgv() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> new CommandSpec(List.of(), Path.of("."), Map.of(), Duration.ofSeconds(1)))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cancelKillsRunningProcessByRunKey() throws Exception {
        CompletableFuture<CommandResult> future =
            CompletableFuture.supplyAsync(() -> runner.run("build-7", slowSpec(), line -> { }));

        assertThat(awaitRegistered(runner, "build-7")).isTrue();

        runner.cancel("build-7");
        CommandResult result = future.get(20, TimeUnit.SECONDS);

        assertThat(result.success()).isFalse();
        assertThat(result.timedOut()).isFalse();
    }

    @Test
    void cancelOfUnknownRunKeyIsNoOp() {
        runner.cancel("never-started");
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void runsBatchFileOnWindows() throws Exception {
        Path script = Files.createTempFile("cicd-stub-", ".cmd");
        Files.writeString(script, "@echo off\r\necho from-batch\r\nexit /b 0\r\n");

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
}
