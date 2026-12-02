package com.local.cicd.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.variable.RenderedVariable;
import java.util.List;
import org.junit.jupiter.api.Test;

class YamlRendererTest {

    private final YamlRenderer renderer = new YamlRenderer();

    @Test
    void buildsNestedStructureSortedByKey() {
        String out = renderer.render(null, List.of(
            new RenderedVariable("spring.datasource.url", "jdbc:mysql://x", false),
            new RenderedVariable("app.name", "demo", false),
            new RenderedVariable("spring.datasource.password", "secret", true)));

        assertThat(out).isEqualTo("""
            app:
              name: demo
            spring:
              datasource:
                password: secret
                url: jdbc:mysql://x
            """);
    }

    @Test
    void rejectsKeyThatIsBothValueAndParent() {
        assertThatThrownBy(() -> renderer.render(null, List.of(
            new RenderedVariable("app", "scalar", false),
            new RenderedVariable("app.name", "demo", false))))
            .isInstanceOf(ConfigRenderException.class)
            .hasMessageContaining("冲突");
    }
}
