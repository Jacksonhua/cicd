package com.local.cicd.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.support.TestProperties;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class SecretCipherTest {

    private final SecretCipher cipher = new SecretCipher(TestProperties.at(Path.of("/tmp")));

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
        assertThatThrownBy(() -> new SecretCipher(new CicdProperties("/tmp", "c2hvcnQ=",
            null, null, null, null, null, null)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CICD_SECRET_KEY");
        assertThatThrownBy(() -> new SecretCipher(new CicdProperties("/tmp",
            "MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDEyMzQ1Njc4OQ==",
            null, null, null, null, null, null)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CICD_SECRET_KEY");
    }

    @Test
    void derivesStableKeyPerPurpose() {
        byte[] first = cipher.derive("webhook-token:demo");
        byte[] again = cipher.derive("webhook-token:demo");

        assertThat(first).hasSize(32).isEqualTo(again);
        assertThat(cipher.derive("webhook-token:other")).isNotEqualTo(first);
    }
}
