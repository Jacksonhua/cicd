package com.local.cicd.exec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CommandSpecTest {

    @Test
    void describeMasksPasswordOptionValue() {
        CommandSpec spec = CommandSpec.of(Path.of("."), "git", "login", "--password", "s3cret");

        assertThat(spec.describe()).isEqualTo("git login --password ***");
        assertThat(spec.describe()).doesNotContain("s3cret");
    }

    @Test
    void describeMasksSensitiveAssignments() {
        CommandSpec spec = CommandSpec.of(Path.of("."), "git", "-c",
            "http.extraHeader=Authorization: Basic abc",
            "-Dspring.datasource.password=abc",
            "TOKEN=xyz",
            "--client-secret=shh");

        assertThat(spec.describe())
            .contains("http.extraHeader=***")
            .contains("spring.datasource.password=***")
            .contains("TOKEN=***")
            .contains("--client-secret=***")
            .doesNotContain("abc")
            .doesNotContain("xyz")
            .doesNotContain("shh");
    }

    @Test
    void describeMasksUrlUserInfo() {
        CommandSpec spec = CommandSpec.of(Path.of("."), "git", "clone",
            "https://user:tok@github.com/org/repo.git");

        assertThat(spec.describe())
            .isEqualTo("git clone https://***@github.com/org/repo.git")
            .doesNotContain("user:tok");
    }

    @Test
    void describeKeepsOrdinaryArguments() {
        CommandSpec spec = CommandSpec.of(Path.of("."), "mvn", "-B", "-DskipTests",
            "clean", "package");

        assertThat(spec.describe()).isEqualTo("mvn -B -DskipTests clean package");
    }

    @Test
    void rejectsNullWorkDir() {
        assertThatThrownBy(() -> new CommandSpec(java.util.List.of("echo"), null, Map.of(),
                Duration.ofSeconds(1)))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void withEnvNullKeepsEmptyEnvironment() {
        CommandSpec spec = CommandSpec.of(Path.of("."), "echo", "ok").withEnv(null);

        assertThat(spec.env()).isEmpty();
    }

    @Test
    void toStringDoesNotLeakEnvValues() {
        CommandSpec spec = CommandSpec.of(Path.of("."), "git", "clone", "https://x/y.git")
            .withEnv(Map.of("DB_PASSWORD", "hunter2", "TOKEN", "abc123"));

        assertThat(spec.toString())
            .contains("DB_PASSWORD", "TOKEN")
            .doesNotContain("hunter2", "abc123");
    }
}
