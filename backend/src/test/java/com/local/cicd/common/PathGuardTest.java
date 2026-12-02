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
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("越界");
    }

    @Test
    void rejectsAbsolutePath() {
        assertThatThrownBy(() -> PathGuard.resolveInside(base, "C:/Windows/x.yml"))
            .isInstanceOf(ApiException.class);
    }
}
