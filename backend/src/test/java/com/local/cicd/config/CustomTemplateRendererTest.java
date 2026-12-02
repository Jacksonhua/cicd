package com.local.cicd.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.variable.RenderedVariable;
import java.util.List;
import org.junit.jupiter.api.Test;

class CustomTemplateRendererTest {

    private final CustomTemplateRenderer renderer = new CustomTemplateRenderer();

    @Test
    void replacesPlaceholders() {
        String out = renderer.render("port: {{app.port}}\nname: {{app.name}}",
            List.of(new RenderedVariable("app.port", "8081", false),
                    new RenderedVariable("app.name", "demo", false)));

        assertThat(out).isEqualTo("port: 8081\nname: demo");
    }

    @Test
    void failsOnUnknownPlaceholder() {
        assertThatThrownBy(() -> renderer.render("x: {{missing.key}}", List.of()))
            .isInstanceOf(ConfigRenderException.class)
            .hasMessageContaining("missing.key");
    }

    @Test
    void leavesVariablesThatAreNotReferencedUnused() {
        assertThat(renderer.render("ok", List.of(new RenderedVariable("a.b", "1", false))))
            .isEqualTo("ok");
    }

    @Test
    void treatsDollarAndBackslashInValueAsLiteral() {
        assertThat(renderer.render("x={{a.b}}", List.of(
            new RenderedVariable("a.b", "a$b\\c", false))))
            .isEqualTo("x=a$b\\c");
    }
}
