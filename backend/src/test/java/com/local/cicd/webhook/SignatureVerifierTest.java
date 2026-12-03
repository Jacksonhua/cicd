package com.local.cicd.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class SignatureVerifierTest {

    private static final String SECRET = "s3cr3t-webhook-token";

    private final SignatureVerifier verifier = new SignatureVerifier();

    /** 独立实现，故意不复用被测代码的 HMAC 路径。 */
    private static String sign(byte[] body, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
    }

    @Test
    void acceptsSignatureComputedOverRawBytes() throws Exception {
        byte[] body = "{\"ref\":\"refs/heads/main\",\"note\":\"中文 \"}".getBytes(StandardCharsets.UTF_8);

        assertThat(verifier.verifyGitHub(body, sign(body, SECRET), SECRET)).isTrue();
    }

    @Test
    void rejectsTamperedBody() throws Exception {
        byte[] body = "{\"after\":\"abc\"}".getBytes(StandardCharsets.UTF_8);
        byte[] tampered = "{\"after\":\"abd\"}".getBytes(StandardCharsets.UTF_8);

        assertThat(verifier.verifyGitHub(tampered, sign(body, SECRET), SECRET)).isFalse();
    }

    @Test
    void rejectsWrongSecret() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);

        assertThat(verifier.verifyGitHub(body, sign(body, "other"), SECRET)).isFalse();
    }

    @Test
    void rejectsMissingOrForeignHeader() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        String sha1 = sign(body, SECRET).replace("sha256=", "sha1=");

        assertThat(verifier.verifyGitHub(body, null, SECRET)).isFalse();
        assertThat(verifier.verifyGitHub(body, "", SECRET)).isFalse();
        assertThat(verifier.verifyGitHub(body, sha1, SECRET)).isFalse();
        assertThat(verifier.verifyGitHub(body, "sha256=", SECRET)).isFalse();
        assertThat(verifier.verifyGitHub(body, sign(body, SECRET), "")).isFalse();
    }

    @Test
    void toleratesUppercaseHex() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        String header = sign(body, SECRET).toUpperCase(java.util.Locale.ROOT);

        assertThat(verifier.verifyGitHub(body, header, SECRET)).isTrue();
    }

    @Test
    void rejectsTruncatedSignature() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        String header = sign(body, SECRET).substring(0, 20);

        assertThat(verifier.verifyGitHub(body, header, SECRET)).isFalse();
    }
}
