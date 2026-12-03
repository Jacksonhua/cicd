package com.local.cicd.support;

import com.local.cicd.build.StageStatus;
import com.local.cicd.build.StageType;
import com.local.cicd.build.log.BuildLog;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class StageTestLog implements BuildLog {

    private final List<String> lines = new CopyOnWriteArrayList<>();

    @Override
    public void line(String text) {
        lines.add(text);
    }

    @Override
    public void stage(StageType type, StageStatus status, String message) {
        lines.add("[" + type + "] " + status + " " + (message == null ? "" : message));
    }

    @Override
    public Path path() {
        return Path.of("build.log");
    }

    public List<String> lines() {
        return List.copyOf(lines);
    }

    public boolean contains(String fragment) {
        return lines.stream().anyMatch(line -> line.contains(fragment));
    }

    public String text() {
        return String.join("\n", lines);
    }
}
