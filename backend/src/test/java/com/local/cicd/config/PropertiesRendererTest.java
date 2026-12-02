package com.local.cicd.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.variable.RenderedVariable;
import java.util.List;
import org.junit.jupiter.api.Test;

class PropertiesRendererTest {

    @Test
    void writesKeyValueLinesSorted() {
        String out = new PropertiesRenderer().render(null, List.of(
            new RenderedVariable("spring.datasource.url", "jdbc:mysql://db:3306/x", false),
            new RenderedVariable("app.name", "demo", false)));

        assertThat(out).isEqualTo("""
            app.name=demo
            spring.datasource.url=jdbc:mysql://db:3306/x
            """);
    }

    @Test
    void escapesBackslashAndNewline() {
        String out = new PropertiesRenderer()
            .render(null, List.of(new RenderedVariable("app.win", "C:\\tmp\nnext", false)));

        assertThat(out).isEqualTo("app.win=C:\\\\tmp\\nnext\n");
    }

    @Test
    void escapesLeadingWhitespace() {
        String out = new PropertiesRenderer()
            .render(null, List.of(new RenderedVariable("app.indented", "  two spaces", false)));

        // 首字符空格必须转义，否则 Properties loader 会在 = 之后吞掉它
        assertThat(out).isEqualTo("app.indented=\\  two spaces\n");
    }
}
