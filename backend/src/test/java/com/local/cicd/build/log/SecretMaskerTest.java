package com.local.cicd.build.log;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class SecretMaskerTest {

    @Test
    void replacesEveryOccurrenceWithFixedWidthMask() {
        SecretMasker masker = SecretMasker.of(List.of("super-secret"));

        assertThat(masker.mask("pw=super-secret; again super-secret"))
            .isEqualTo("pw=********; again ********");
    }

    @Test
    void masksLongerSecretsFirst() {
        SecretMasker masker = SecretMasker.of(List.of("abc", "abcdefgh", "abcd"));

        assertThat(masker.mask("abcdefgh")).isEqualTo("********");
    }

    @Test
    void ignoresBlankAndTooShortValues() {
        SecretMasker masker = SecretMasker.of(java.util.Arrays.asList(null, "", "  ", "ab", "abcd"));

        assertThat(masker.size()).isEqualTo(1);
        assertThat(masker.mask("ab and abcd")).isEqualTo("ab and ********");
    }

    @Test
    void returnsInputWhenNothingToMask() {
        assertThat(SecretMasker.none().mask("plain text")).isEqualTo("plain text");
        assertThat(SecretMasker.none().mask(null)).isNull();
    }
}
