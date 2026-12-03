package com.local.cicd.retention;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.local.cicd.settings.EffectiveSettings;
import com.local.cicd.settings.SettingsService;
import com.local.cicd.support.TestProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RetentionServiceTest {

    @TempDir
    Path home;

    private RetentionService service(int logDays, int workspaceKeep, Set<Path> active) {
        SettingsService settings = mock(SettingsService.class);
        when(settings.effective()).thenReturn(
            new EffectiveSettings(2, logDays, workspaceKeep, "", "Asia/Shanghai"));
        return new RetentionService(TestProperties.at(home), settings, () -> active);
    }

    private Path file(Path path, int daysAgo) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, "x");
        Files.setLastModifiedTime(path,
            FileTime.from(Instant.now().minus(daysAgo, ChronoUnit.DAYS)));
        return path;
    }

    @Test
    void deletesOnlyExpiredLogs() throws Exception {
        Path old = file(home.resolve("logs/demo/1.log"), 40);
        Path fresh = file(home.resolve("logs/demo/2.log"), 1);

        RetentionReport report = service(30, 5, Set.of()).runOnce();

        assertThat(report.deletedLogs()).isEqualTo(1);
        assertThat(old).doesNotExist();
        assertThat(fresh).exists();
    }

    @Test
    void keepsLogsOfQueuedAndRunningBuilds() throws Exception {
        Path active = file(home.resolve("logs/demo/3.log"), 40).toAbsolutePath().normalize();

        RetentionReport report = service(30, 5, Set.of(active)).runOnce();

        assertThat(report.deletedLogs()).isZero();
        assertThat(active).exists();
    }

    @Test
    void ignoresFilesThatAreNotLogs() throws Exception {
        Path note = file(home.resolve("logs/demo/README.md"), 400);

        service(30, 5, Set.of()).runOnce();

        assertThat(note).exists();
    }

    @Test
    void keepsNewestWorkspacesByBuildNumber() throws Exception {
        for (int buildNo = 1; buildNo <= 7; buildNo++) {
            Files.createDirectories(home.resolve("workspaces/demo/" + buildNo));
        }

        RetentionReport report = service(30, 3, Set.of()).runOnce();

        assertThat(report.deletedWorkspaces()).isEqualTo(4);
        assertThat(home.resolve("workspaces/demo/1")).doesNotExist();
        assertThat(home.resolve("workspaces/demo/4")).doesNotExist();
        assertThat(home.resolve("workspaces/demo/5")).exists();
        assertThat(home.resolve("workspaces/demo/6")).exists();
        assertThat(home.resolve("workspaces/demo/7")).exists();
    }

    @Test
    void sortsBuildNumbersNumericallyNotLexically() throws Exception {
        for (int buildNo = 1; buildNo <= 12; buildNo++) {
            Files.createDirectories(home.resolve("workspaces/demo/" + buildNo));
        }

        service(30, 2, Set.of()).runOnce();

        assertThat(home.resolve("workspaces/demo/11")).exists();
        assertThat(home.resolve("workspaces/demo/12")).exists();
        assertThat(home.resolve("workspaces/demo/9")).doesNotExist();
    }

    @Test
    void neverDeletesDeployOrReposOrUnknownWorkspaceEntries() throws Exception {
        Path deployConfig = file(home.resolve("deploy/demo/config/application-prod.yml"), 400);
        Path mirrorHead = file(home.resolve("repos/demo.git/HEAD"), 400);
        Path manual = Files.createDirectories(home.resolve("workspaces/demo/manual-notes"));
        Files.createDirectories(home.resolve("workspaces/demo/1"));
        Files.createDirectories(home.resolve("workspaces/demo/2"));

        RetentionReport report = service(1, 1, Set.of()).runOnce();

        assertThat(report.deletedWorkspaces()).isEqualTo(1);
        assertThat(deployConfig).exists();
        assertThat(mirrorHead).exists();
        assertThat(manual).exists();
        assertThat(home.resolve("workspaces/demo/1")).doesNotExist();
        assertThat(home.resolve("workspaces/demo/2")).exists();
    }

    @Test
    void isNoOpOnEmptyHome() {
        RetentionReport report = service(30, 5, Set.of()).runOnce();

        assertThat(report.deletedLogs()).isZero();
        assertThat(report.deletedWorkspaces()).isZero();
        assertThat(report.errors()).isEmpty();
    }
}
