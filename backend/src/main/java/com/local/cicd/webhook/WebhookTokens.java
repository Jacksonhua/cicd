package com.local.cicd.webhook;

import com.local.cicd.common.SecretCipher;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import org.springframework.stereotype.Component;

@Component
public class WebhookTokens {

    private static final int TOKEN_LENGTH = 32;

    private final SecretCipher cipher;

    public WebhookTokens(SecretCipher cipher) {
        this.cipher = cipher;
    }

    /**
     * 项目 webhook token：由 CICD_SECRET_KEY 派生，不落库、可随时重算，按 slug 隔离。
     * 输出 32 个 base64url 字符（192 bit 熵），可直接放进 URL 路径段。
     */
    public String tokenFor(String slug) {
        byte[] raw = cipher.derive("webhook-token:" + slug);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
            .substring(0, TOKEN_LENGTH);
    }

    public boolean matches(String slug, String candidate) {
        return constantTimeEquals(tokenFor(slug), candidate);
    }

    /**
     * 先各自 SHA-256 再比较：MessageDigest.isEqual 在长度不同时会立刻返回，
     * 直接比较原串会泄漏 token 长度，摘要后两侧长度恒为 32 字节。
     */
    public static boolean constantTimeEquals(String expected, String actual) {
        return MessageDigest.isEqual(sha256(expected), sha256(actual));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                .digest(value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256", e);
        }
    }
}
