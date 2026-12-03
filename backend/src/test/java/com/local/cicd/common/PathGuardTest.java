package com.local.cicd.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class PathGuardTest {

    private final Path base = Path.of("/srv/cicd/deploy/demo").toAbsolutePath();

    @Test
    void resolvesRelativePathInsideBase() {
        assertThat(PathGuard.resolveInside(base, "config/application-prod.yml"))
            .isEqualTo(base.resolve("config/application-prod.yml"));
    }

    @Test
    void rejectsDotDotEscape() {
        assertThatThrownBy(() -> PathGuard.resolveInside(base, "../other/x.yml"))
            .isInstanceOfSatisfying(ApiException.class, e ->
                assertThat(e.code()).isEqualTo("INVALID_PATH"));
    }

    @Test
    void rejectsNestedEscape() {
        assertThatThrownBy(() -> PathGuard.resolveInside(base, "config/../../x.yml"))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("越界");
    }

    @Test
    void rejectsAbsolutePathOnAnyPlatform() {
        // 用当前平台的根目录拼绝对路径：Windows 是 C:\，Linux 是 /
        String absolute = base.getRoot().resolve("etc/passwd").toString();

        assertThatThrownBy(() -> PathGuard.resolveInside(base, absolute))
            .isInstanceOf(ApiException.class);
    }

    @Test
    void rejectsBlankRelativePath() {
        assertThatThrownBy(() -> PathGuard.resolveInside(base, "  "))
            .isInstanceOf(ApiException.class);
    }

    @Test
    void requireInsideAcceptsAbsoluteChildAndRejectsEverythingElse() {
        Path root = Path.of("/srv/cicd").toAbsolutePath();

        assertThat(PathGuard.isInside(root, root.resolve("logs/demo/1.log"))).isTrue();
        assertThat(PathGuard.isInside(root, root)).isFalse();
        assertThat(PathGuard.isInside(root, root.resolve("../etc/passwd"))).isFalse();
        assertThat(PathGuard.requireInside(root, root.resolve("logs/demo/1.log")))
            .isEqualTo(root.resolve("logs/demo/1.log"));
    }

    @Test
    void requireInsideRejectsTheBaseDirectoryItself() {
        Path root = Path.of("/srv/cicd").toAbsolutePath();

        assertThatThrownBy(() -> PathGuard.requireInside(root, root))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("越界");
    }

    @Test
    void requireInsideRejectsSiblingWithSharedPrefix() {
        Path root = Path.of("/srv/cicd").toAbsolutePath();

        assertThatThrownBy(() -> PathGuard.requireInside(root, Path.of("/srv/cicd-backup/x")))
            .isInstanceOf(ApiException.class);
    }
}
