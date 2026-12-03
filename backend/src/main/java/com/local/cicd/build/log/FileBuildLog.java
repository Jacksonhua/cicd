package com.local.cicd.build.log;

import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

public class FileBuildLog implements BuildLog, AutoCloseable {

    private final Path path;
    private final SecretMasker masker;
    private final BufferedWriter writer;
    private StageType currentStage;

    public FileBuildLog(Path path, SecretMasker masker) {
        this.path = path;
        this.masker = masker;
        try {
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            this.writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING);
        } catch (IOException e) {
            throw new BuildLogException("创建构建日志失败: " + path, e);
        }
    }

    @Override
    public synchronized void line(String text) {
        String prefix = currentStage == null ? "BUILD" : currentStage.name();
        write(prefix, text == null ? "" : text);
    }

    @Override
    public synchronized void stage(StageType type, StageStatus status, String message) {
        if (status == StageStatus.RUNNING) {
            currentStage = type;
        }
        String detail = message == null || message.isBlank() ? "" : " " + message;
        write(type.name(), "== " + status.name() + detail);
    }

    @Override
    public Path path() {
        return path;
    }

    public Path file() {
        return path;
    }

    private void write(String prefix, String text) {
        try {
            writer.write("[" + prefix + "] " + masker.mask(text));
            writer.newLine();
            writer.flush();
        } catch (IOException e) {
            throw new BuildLogException("写构建日志失败: " + path, e);
        }
    }

    @Override
    public synchronized void close() {
        try {
            writer.close();
        } catch (IOException ignored) {
            // 关闭失败不改变构建结论
        }
    }
}
