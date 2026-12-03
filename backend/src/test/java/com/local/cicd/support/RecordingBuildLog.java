package com.local.cicd.support;

import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import com.local.cicd.build.log.BuildLog;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class RecordingBuildLog implements BuildLog {

    private final Path path;
    private final List<String> lines = new ArrayList<>();

    public RecordingBuildLog() {
        this(Path.of("build.log"));
    }

    public RecordingBuildLog(Path path) {
        this.path = path;
    }

    @Override
    public void line(String text) {
        lines.add(text);
    }

    @Override
    public void stage(StageType type, StageStatus status, String message) {
        lines.add(type + ":" + status + (message == null ? "" : ":" + message));
    }

    @Override
    public Path path() {
        return path;
    }

    public List<String> lines() {
        return List.copyOf(lines);
    }
}
