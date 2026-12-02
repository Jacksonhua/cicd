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
}
