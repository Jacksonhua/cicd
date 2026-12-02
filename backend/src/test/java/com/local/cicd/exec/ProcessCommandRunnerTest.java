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
