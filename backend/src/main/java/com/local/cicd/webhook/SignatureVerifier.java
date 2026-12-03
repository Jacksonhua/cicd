package com.local.cicd.webhook;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

@Component
public class SignatureVerifier {

    private static final String PREFIX = "sha256=";
    private static final String ALGORITHM = "HmacSHA256";

    /**
     * GitHub 的 X-Hub-Signature-256 = "sha256=" + hex(HMAC-SHA256(rawBody, secret))。
     * rawBody 必须是请求体的原始字节：换行、空格、字段顺序都不能被重新序列化。
     */
    public boolean verifyGitHub(byte[] rawBody, String header, String secret) {
        if (rawBody == null || rawBody.length == 0
            || header == null || secret == null || secret.isEmpty()) {
            return false;
        }
        String normalized = header.trim().toLowerCase(Locale.ROOT);
        if (!normalized.startsWith(PREFIX) || normalized.length() != PREFIX.length() + 64) {
            return false;
        }
        String expected = PREFIX + HexFormat.of().formatHex(hmac(rawBody, secret));
        return WebhookTokens.constantTimeEquals(expected, normalized);
    }

    static byte[] hmac(byte[] body, String secret) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM));
            return mac.doFinal(body);
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 计算失败", e);
        }
    }
}
