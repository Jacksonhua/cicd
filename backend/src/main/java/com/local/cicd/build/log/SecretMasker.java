package com.local.cicd.build.log;

import com.local.cicd.common.Masker;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * 日志层脱敏。低于 4 个字符的值不参与替换：单字符密码会把整份日志打成星号，
 * 反而让排障失效；这类值在预览与快照里同样不会以明文出现。
 */
public final class SecretMasker {

    private static final int MIN_MASK_LENGTH = 4;

    private final List<String> secrets;

    private SecretMasker(List<String> secrets) {
        this.secrets = secrets;
    }

    public static SecretMasker none() {
        return new SecretMasker(List.of());
    }

    public static SecretMasker of(Collection<String> values) {
        if (values == null) {
            return none();
        }
        List<String> secrets = values.stream()
            .filter(value -> value != null && value.length() >= MIN_MASK_LENGTH)
            .distinct()
            .sorted(Comparator.comparingInt(String::length).reversed())
            .toList();
        return new SecretMasker(secrets);
    }

    public String mask(String text) {
        if (text == null || text.isEmpty() || secrets.isEmpty()) {
            return text;
        }
        String result = text;
        for (String secret : secrets) {
            result = result.replace(secret, Masker.MASK);
        }
        return result;
    }

    public int size() {
        return secrets.size();
    }
}
