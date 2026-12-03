package com.local.cicd.retention;

import com.local.cicd.common.ApiException;
import com.local.cicd.common.CicdProperties;
import com.local.cicd.common.PathGuard;
import com.local.cicd.settings.EffectiveSettings;
import com.local.cicd.settings.SettingsService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class RetentionService {

    private static final Logger log = LoggerFactory.getLogger(RetentionService.class);

    private static final Pattern BUILD_NO_DIR = Pattern.compile("\\d{1,9}");
    private static final String LOG_SUFFIX = ".log";

    private final Path home;
    private final Path deployRoot;
    private final SettingsService settings;
    private final ActiveBuildLogs activeLogs;

    public RetentionService(CicdProperties properties, SettingsService settings,
                            ActiveBuildLogs activeLogs) {
        this.home = Path.of(properties.home()).toAbsolutePath().normalize();
        this.deployRoot = home.resolve("deploy");
        this.settings = settings;
        this.activeLogs = activeLogs;
    }

    public RetentionReport runOnce() {
        EffectiveSettings current = settings.effective();
        List<String> errors = new ArrayList<>();

        int deletedLogs = purgeLogs(current.logRetentionDays(), errors);
        int deletedWorkspaces = purgeWorkspaces(current.workspaceRetention(), errors);

        RetentionReport report = new RetentionReport(deletedLogs, deletedWorkspaces, errors);
        log.info("保留策略清理完成: 日志={} 工作区={} 失败={}",
            deletedLogs, deletedWorkspaces, errors.size());
        return report;
    }

    private int purgeLogs(int retentionDays, List<String> errors) {
        Path logsRoot = home.resolve("logs");
        if (!Files.isDirectory(logsRoot)) {
            return 0;
        }
        Instant cutoff = Instant.now().minus(Math.max(1, retentionDays), ChronoUnit.DAYS);
        Set<Path> active = activeLogs.paths();
        int deleted = 0;

        for (Path projectDir : children(logsRoot, errors)) {
            for (Path candidate : children(projectDir, errors)) {
                if (!Files.isRegularFile(candidate)
                    || !candidate.getFileName().toString().endsWith(LOG_SUFFIX)) {
                    continue;
                }
                Path normalized = candidate.toAbsolutePath().normalize();
                if (active.contains(normalized) || !olderThan(normalized, cutoff)) {
                    continue;
                }
                if (deleteFile(normalized, logsRoot, errors)) {
                    deleted++;
                }
            }
        }
        return deleted;
    }

    private int purgeWorkspaces(int retention, List<String> errors) {
        Path workspacesRoot = home.resolve("workspaces");
        if (!Files.isDirectory(workspacesRoot)) {
            return 0;
        }
        int keep = Math.max(1, retention);
        int deleted = 0;

        for (Path projectDir : children(workspacesRoot, errors)) {
            List<Path> builds = new ArrayList<>();
            for (Path candidate : children(projectDir, errors)) {
                if (Files.isDirectory(candidate)
                    && BUILD_NO_DIR.matcher(candidate.getFileName().toString()).matches()) {
                    builds.add(candidate);
                }
                // 非数字目录一律不碰：可能是人为放进去的调试产物，删错比留脏更糟
            }
            builds.sort(Comparator.comparingInt(
                p -> Integer.parseInt(p.getFileName().toString())));

            int keepFrom = Math.max(0, builds.size() - keep);
            for (int i = 0; i < keepFrom; i++) {
                if (deleteTree(builds.get(i), workspacesRoot, errors)) {
                    deleted++;
                }
            }
        }
        return deleted;
    }

    private boolean deleteFile(Path target, Path base, List<String> errors) {
        try {
            guard(target, base);
            Files.deleteIfExists(target);
            return true;
        } catch (IOException | RuntimeException e) {
            errors.add(describe(target) + ": " + e.getMessage());
            return false;
        }
    }

    private boolean deleteTree(Path dir, Path base, List<String> errors) {
        try {
            guard(dir, base);
            try (Stream<Path> walk = Files.walk(dir)) {
                for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
            return true;
        } catch (IOException | RuntimeException e) {
            errors.add(describe(dir) + ": " + e.getMessage());
            return false;
        }
    }

    /** 三道闸门：在 CICD_HOME 下、在本次清理的基目录下、不是 deploy。任何一条不满足就拒绝。 */
    private void guard(Path target, Path base) {
        PathGuard.requireInside(home, target);
        PathGuard.requireInside(base, target);
        if (target.toAbsolutePath().normalize().startsWith(deployRoot)) {
            throw ApiException.badRequest("INVALID_PATH", "拒绝删除部署目录: " + target);
        }
    }

    /** Files.walk 默认不跟随符号链接，删到链接本身即止，不会穿到 CICD_HOME 外面。 */
    private List<Path> children(Path dir, List<String> errors) {
        try (Stream<Path> stream = Files.list(dir)) {
            return stream.toList();
        } catch (IOException e) {
            errors.add(describe(dir) + ": " + e.getMessage());
            return List.of();
        }
    }

    private static boolean olderThan(Path file, Instant cutoff) {
        try {
            FileTime time = Files.getLastModifiedTime(file);
            return time.toInstant().isBefore(cutoff);
        } catch (IOException e) {
            return false;
        }
    }

    /** 只记相对 CICD_HOME 的路径，日志里不出现宿主机的绝对路径。 */
    private String describe(Path path) {
        Path normalized = path.toAbsolutePath().normalize();
        return normalized.startsWith(home) ? home.relativize(normalized).toString() : "<outside>";
    }
}
