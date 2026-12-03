package com.local.cicd.webhook;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 投递幂等 id：优先用平台头发，缺失时用 payload 摘要兜底（同一 payload 重放仍会去重）。 */
public final class WebhookDeliveryIds {

    private static final int MAX_LENGTH = 64;

    private WebhookDeliveryIds() {
    }

    public static String of(WebhookHeaders headers, byte[] body) {
        String explicit = firstNonBlank(headers.deliveryId(), headers.gitlabEventUuid());
        if (explicit != null) {
            String trimmed = explicit.trim();
            return trimmed.length() > MAX_LENGTH ? trimmed.substring(0, MAX_LENGTH) : trimmed;
        }
        return "h-" + hex(body).substring(0, 46);
    }

    private static String hex(byte[] body) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(body == null ? new byte[0] : body);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256", e);
        }
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }
}
