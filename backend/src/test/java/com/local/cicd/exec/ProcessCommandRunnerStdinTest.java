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
