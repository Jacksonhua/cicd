package com.local.cicd.common;

import java.nio.file.Path;

public final class PathGuard {

    private PathGuard() {
    }

    public static Path resolveInside(Path base, String relative) {
        if (relative == null || relative.isBlank()) {
            throw ApiException.badRequest("INVALID_PATH", "路径不能为空");
        }
        Path normalizedBase = base.toAbsolutePath().normalize();
        Path candidate = normalizedBase.resolve(relative).normalize();
        if (!candidate.startsWith(normalizedBase)) {
            throw ApiException.badRequest("INVALID_PATH",
                "路径越界: " + relative + " 必须位于 " + normalizedBase);
        }
        return candidate;
    }
}
