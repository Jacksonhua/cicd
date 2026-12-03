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

    /** 绝对路径形态的越界判断：candidate 必须严格位于 base 之下（不含 base 本身）。 */
    public static boolean isInside(Path base, Path candidate) {
        if (base == null || candidate == null) {
            return false;
        }
        Path normalizedBase = base.toAbsolutePath().normalize();
        Path normalizedCandidate = candidate.toAbsolutePath().normalize();
        return normalizedCandidate.startsWith(normalizedBase)
            && !normalizedCandidate.equals(normalizedBase);
    }

    public static Path requireInside(Path base, Path candidate) {
        if (!isInside(base, candidate)) {
            throw ApiException.badRequest("INVALID_PATH",
                "路径越界: " + candidate + " 必须位于 " + base);
        }
        return candidate.toAbsolutePath().normalize();
    }
}
