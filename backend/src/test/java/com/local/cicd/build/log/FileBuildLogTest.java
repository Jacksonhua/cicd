package com.local.cicd.build.log;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileBuildLogTest {

    @TempDir
    Path tempDir;

    @Test
    void prefixesStageMasksSecretsAndFlushes() throws Exception {
        Path file = tempDir.resolve("logs/demo/1.log");

        FileBuildLog log = new FileBuildLog(file, SecretMasker.of(List.of("super-secret")));
        try (log) {
            log.stage(StageType.CLONE, StageStatus.RUNNING, "开始克隆");
            log.line("token=super-secret");
            log.stage(StageType.CLONE, StageStatus.SUCCESS, "完成");
        }

        assertThat(log.file()).isEqualTo(file);
        String content = Files.readString(file, StandardCharsets.UTF_8);
        assertThat(content).contains("[CLONE] == RUNNING 开始克隆");
        assertThat(content).contains("[CLONE] token=********");
        assertThat(content).contains("[CLONE] == SUCCESS 完成");
        assertThat(content).doesNotContain("super-secret");
    }

    @Test
    void usesBuildPrefixBeforeAnyStage() throws Exception {
        Path file = tempDir.resolve("logs/demo/2.log");

        try (FileBuildLog log = new FileBuildLog(file, SecretMasker.none())) {
            log.line("构建 #2 开始");
        }

        assertThat(Files.readString(file)).contains("[BUILD] 构建 #2 开始");
    }

    @Test
    void truncatesPreviousFileForSameBuild() throws Exception {
        Path file = tempDir.resolve("logs/demo/3.log");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "stale\n");

        try (FileBuildLog log = new FileBuildLog(file, SecretMasker.none())) {
            log.line("fresh");
        }

        assertThat(Files.readString(file)).doesNotContain("stale").contains("fresh");
    }
}
