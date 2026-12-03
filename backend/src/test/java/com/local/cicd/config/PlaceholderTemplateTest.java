package com.local.cicd.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class PlaceholderTemplateTest {

    @Test
    void replacesDoubleBracePlaceholders() {
        String out = PlaceholderTemplate.substitute(
            "port: {{app.port}}\nname: {{ app.name }}",
            Map.of("app.port", "8081", "app.name", "demo"));

        assertThat(out).isEqualTo("port: 8081\nname: demo");
    }

    @Test
    void leavesComposeStyleDollarPlaceholdersUntouched() {
        String out = PlaceholderTemplate.substitute(
            "image: {{image.repo}}:${TAG}\npassword: ${DB_PASSWORD}",
            Map.of("image.repo", "team/demo"));

        assertThat(out).isEqualTo("image: team/demo:${TAG}\npassword: ${DB_PASSWORD}");
    }

    @Test
    void doesNotRescanReplacementValue() {
        String out = PlaceholderTemplate.substitute(
            "a={{x}}", Map.of("x", "{{y}}"));

        assertThat(out).isEqualTo("a={{y}}");
    }

    @Test
    void failsOnUnknownKey() {
        assertThatThrownBy(() -> PlaceholderTemplate.substitute("x={{missing.key}}", Map.of()))
            .isInstanceOf(ConfigRenderException.class)
            .hasMessageContaining("missing.key");
    }

    @Test
    void failsOnNullTemplate() {
        assertThatThrownBy(() -> PlaceholderTemplate.substitute(null, Map.of()))
            .isInstanceOf(ConfigRenderException.class);
    }
}
