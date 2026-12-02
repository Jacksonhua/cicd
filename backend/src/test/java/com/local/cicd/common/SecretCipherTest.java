package com.local.cicd.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SecretCipherTest {

    private static final String KEY = "dGVzdC1rZXktMzItYnl0ZXMtbG9uZy1mb3ItYWVzMjU2ISE=";
    private final SecretCipher cipher = new SecretCipher(new CicdProperties("/tmp", KEY));

    @Test
    void roundTripsUnicodeValue() {
        String plain = "密码-中文-!@#$%^&*()";
        String encrypted = cipher.encrypt(plain);

        assertThat(encrypted).startsWith("v1:").doesNotContain(plain);
        assertThat(cipher.decrypt(encrypted)).isEqualTo(plain);
    }

    @Test
    void producesDifferentCiphertextForSameInput() {
        assertThat(cipher.encrypt("same")).isNotEqualTo(cipher.encrypt("same"));
    }

    @Test
    void rejectsTamperedCiphertext() {
        String encrypted = cipher.encrypt("secret");
        String tampered = encrypted.substring(0, encrypted.length() - 4) + "AAAA";

        assertThatThrownBy(() -> cipher.decrypt(tampered))
            .isInstanceOf(SecretCipherException.class);
    }

    @Test
    void returnsNullForNullInput() {
        assertThat(cipher.encrypt(null)).isNull();
        assertThat(cipher.decrypt(null)).isNull();
    }

    @Test
    void rejectsKeyThatIsNot32Bytes() {
        assertThatThrownBy(() -> new SecretCipher(new CicdProperties("/tmp", "c2hvcnQ=")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CICD_SECRET_KEY");
    }
}
