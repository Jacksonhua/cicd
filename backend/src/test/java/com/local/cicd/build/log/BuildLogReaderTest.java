package com.local.cicd.build.log;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BuildLogReaderTest {

    @TempDir
    Path tempDir;

    @Test
    void returnsOnlyCompleteLinesAndNewOffset() throws Exception {
        Path file = tempDir.resolve("1.log");
        Files.writeString(file, "[CLONE] a\n[CLONE] b\n[CLONE] partial", StandardCharsets.UTF_8);

        BuildLogReader.Tail tail = BuildLogReader.read(file, 0);

        assertThat(tail.lines()).containsExactly("[CLONE] a", "[CLONE] b");
        assertThat(tail.offset()).isEqualTo(("[CLONE] a\n[CLONE] b\n").getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    void continuesFromOffset() throws Exception {
        Path file = tempDir.resolve("2.log");
        Files.writeString(file, "[CLONE] a\n", StandardCharsets.UTF_8);
        BuildLogReader.Tail first = BuildLogReader.read(file, 0);

        Files.writeString(file, "[BUILD] b\n", StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        BuildLogReader.Tail second = BuildLogReader.read(file, first.offset());

        assertThat(second.lines()).containsExactly("[BUILD] b");
        assertThat(BuildLogReader.read(file, second.offset()).lines()).isEmpty();
    }

    @Test
    void returnsEmptyForMissingFile() {
        BuildLogReader.Tail tail = BuildLogReader.read(tempDir.resolve("missing.log"), 5);

        assertThat(tail.lines()).isEmpty();
        assertThat(tail.offset()).isEqualTo(5);
    }
}
