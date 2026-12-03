package com.local.cicd.common;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

@Component
public class SecretCipher {

    private static final String PREFIX = "v1:";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BYTES = 32;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public SecretCipher(CicdProperties properties) {
        this.key = new SecretKeySpec(decodeKey(properties.secretKey()), "AES");
    }

    private static byte[] decodeKey(String base64) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException("CICD_SECRET_KEY 未设置：需要 base64 编码的 32 字节密钥");
        }
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("CICD_SECRET_KEY 不是合法的 base64", e);
        }
        if (raw.length != KEY_BYTES) {
            throw new IllegalStateException(
                "CICD_SECRET_KEY 必须解码为 32 字节，当前为 " + raw.length + " 字节");
        }
        return raw;
    }

    public String encrypt(String plain) {
        if (plain == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] payload = ByteBuffer.allocate(iv.length + cipherText.length)
                .put(iv).put(cipherText).array();
            return PREFIX + Base64.getEncoder().encodeToString(payload);
        } catch (Exception e) {
            throw new SecretCipherException("加密失败", e);
        }
    }

    public String decrypt(String payload) {
        if (payload == null) {
            return null;
        }
        if (!payload.startsWith(PREFIX)) {
            throw new SecretCipherException("密文格式不支持，缺少 v1: 前缀");
        }
        try {
            byte[] raw = Base64.getDecoder().decode(payload.substring(PREFIX.length()));
            byte[] iv = new byte[IV_LENGTH];
            byte[] cipherText = new byte[raw.length - IV_LENGTH];
            ByteBuffer.wrap(raw).get(iv).get(cipherText);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new SecretCipherException("解密失败", e);
        }
    }

    /** 用主密钥派生用途隔离的子密钥：同一 purpose 恒定，不同 purpose 互不相关，不泄漏主密钥。 */
    public byte[] derive(String purpose) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(("cicd:" + purpose).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new SecretCipherException("派生子密钥失败", e);
        }
    }
}
