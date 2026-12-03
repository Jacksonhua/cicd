package com.local.cicd.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.common.SecretCipher;
import com.local.cicd.support.TestProperties;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class WebhookTokensTest {

    private final WebhookTokens tokens =
        new WebhookTokens(new SecretCipher(TestProperties.at(Path.of("/tmp"))));

    @Test
    void producesPathSafeTokenOfFixedLength() {
        String token = tokens.tokenFor("demo");

        assertThat(token).hasSize(32).matches("[A-Za-z0-9_-]{32}");
    }

    @Test
    void isStablePerSlugAndDiffersAcrossSlugs() {
        assertThat(tokens.tokenFor("demo")).isEqualTo(tokens.tokenFor("demo"));
        assertThat(tokens.tokenFor("demo")).isNotEqualTo(tokens.tokenFor("demo2"));
    }

    @Test
    void matchesOnlyTheExactToken() {
        String token = tokens.tokenFor("demo");

        assertThat(tokens.matches("demo", token)).isTrue();
        assertThat(tokens.matches("demo", token + "x")).isFalse();
        assertThat(tokens.matches("demo", token.substring(1))).isFalse();
        assertThat(tokens.matches("demo", null)).isFalse();
        assertThat(tokens.matches("demo", "")).isFalse();
        assertThat(tokens.matches("other", token)).isFalse();
    }

    @Test
    void comparesWithoutLengthLeak() {
        assertThat(WebhookTokens.constantTimeEquals("abc", "abc")).isTrue();
        assertThat(WebhookTokens.constantTimeEquals("abc", "abcd")).isFalse();
        assertThat(WebhookTokens.constantTimeEquals(null, null)).isTrue();
        assertThat(WebhookTokens.constantTimeEquals("abc", null)).isFalse();
    }
}
