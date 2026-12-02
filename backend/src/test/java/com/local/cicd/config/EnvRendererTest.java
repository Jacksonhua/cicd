package com.local.cicd.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.variable.RenderedVariable;
import java.util.List;
import org.junit.jupiter.api.Test;

class EnvRendererTest {

    private final EnvRenderer renderer = new EnvRenderer();

    @Test
    void convertsDottedKeysToUpperSnakeAndSorts() {
        String out = renderer.render(null, List.of(
            new RenderedVariable("spring.datasource.password", "p@ss", true),
            new RenderedVariable("app.port", "8081", false)));

        assertThat(out).isEqualTo("""
            APP_PORT=8081
            SPRING_DATASOURCE_PASSWORD=p@ss
            """);
    }

    @Test
    void quotesValuesWithWhitespaceOrSpecialChars() {
        String out = renderer.render(null, List.of(
            new RenderedVariable("app.name", "my shop", false),
            new RenderedVariable("app.path", "/opt/app", false)));

        assertThat(out).isEqualTo("""
            APP_NAME="my shop"
            APP_PATH=/opt/app
            """);
    }

    @Test
    void keepsEmptyValue() {
        assertThat(renderer.render(null, List.of(new RenderedVariable("app.empty", "", false))))
            .isEqualTo("APP_EMPTY=\n");
    }

    @Test
    void convertsIllegalCharactersToUnderscore() {
        assertThat(renderer.render(null, List.of(new RenderedVariable("app-name.v2", "x", false))))
            .isEqualTo("APP_NAME_V2=x\n");
    }

    @Test
    void escapesDollarForComposeInterpolation() {
        String out = renderer.render(null, List.of(
            new RenderedVariable("db.password", "p@ss$word", true)));

        // compose 对双引号内的 $ 同样做插值，必须输出 $$
        assertThat(out).isEqualTo("DB_PASSWORD=\"p@ss$$word\"\n");
    }

    @Test
    void escapesNewlinesSoMultiLineValueStaysOneLine() {
        String out = renderer.render(null, List.of(
            new RenderedVariable("tls.cert", "line1\nline2", true)));

        // .env 是逐行解析的，换行必须变成字面量 \n，否则第二行会被当成新的 KEY=VALUE
        assertThat(out).isEqualTo("TLS_CERT=\"line1\\nline2\"\n");
        assertThat(out).doesNotContain("line1\nline2");
    }

    @Test
    void normalizesCrLfAndCrToLiteralNewline() {
        String out = renderer.render(null, List.of(
            new RenderedVariable("json.doc", "a\r\nb\rc", false)));

        assertThat(out).isEqualTo("JSON_DOC=\"a\\nb\\rc\"\n");
    }

    @Test
    void rejectsKeyCollisionAfterConversion() {
        assertThatThrownBy(() -> renderer.render(null, List.of(
            new RenderedVariable("app.name", "a", false),
            new RenderedVariable("app_name", "b", false))))
            .isInstanceOf(ConfigRenderException.class)
            .hasMessageContaining("冲突");
    }
}
