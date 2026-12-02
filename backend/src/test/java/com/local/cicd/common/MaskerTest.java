package com.local.cicd.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MaskerTest {

    @Test
    void masksNonEmptyValueWithFixedWidth() {
        assertThat(Masker.mask("a")).isEqualTo("********");
        assertThat(Masker.mask("a-very-long-secret-value")).isEqualTo("********");
    }

    @Test
    void keepsNullAsNull() {
        assertThat(Masker.mask(null)).isNull();
    }
}
