package com.local.cicd.common;

import java.text.Normalizer;
import java.util.Locale;

public final class Slug {

    private static final int MAX = 64;
    private static final java.util.regex.Pattern SEPARATORS =
        java.util.regex.Pattern.compile("[^\\p{IsAlphabetic}\\p{IsDigit}]+");
    private static final java.util.regex.Pattern LEADING = java.util.regex.Pattern.compile("^-+");
    private static final java.util.regex.Pattern TRAILING = java.util.regex.Pattern.compile("-+$");

    private Slug() {
    }

    public static String from(String name) {
        if (name == null) {
            return "project";
        }
        String normalized = Normalizer.normalize(name, Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT);
        normalized = SEPARATORS.matcher(normalized).replaceAll("-");
        normalized = LEADING.matcher(normalized).replaceAll("");
        normalized = TRAILING.matcher(normalized).replaceAll("");
        if (normalized.isEmpty()) {
            return "project";
        }
        // 先按 code point 截断，再补一次去尾：避免劈开代理对，也避免截出结尾的 '-'
        return TRAILING.matcher(truncate(normalized, MAX)).replaceAll("");
    }

    public static String withSuffix(String slug, int n) {
        if (n <= 1) {
            return slug;
        }
        String suffix = "-" + n;
        int keep = MAX - suffix.length();
        if (keep <= 0) {
            return String.valueOf(n);
        }
        String head = TRAILING.matcher(truncate(slug, keep)).replaceAll("");
        return head.isEmpty() ? String.valueOf(n) : head + suffix;
    }

    private static String truncate(String value, int maxCodePoints) {
        if (value.codePointCount(0, value.length()) <= maxCodePoints) {
            return value;
        }
        return value.substring(0, value.offsetByCodePoints(0, maxCodePoints));
    }
}
