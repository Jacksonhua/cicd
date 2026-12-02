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
}
