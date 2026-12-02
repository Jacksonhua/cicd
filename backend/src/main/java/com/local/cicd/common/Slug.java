package com.local.cicd.common;

import java.text.Normalizer;
import java.util.Locale;

public final class Slug {

    private static final int MAX = 64;

    private Slug() {
    }

    public static String from(String name) {
        if (name == null) {
            return "project";
        }
        String normalized = Normalizer.normalize(name, Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT)
            .replaceAll("[^\\p{IsAlphabetic}\\p{IsDigit}]+", "-")
            .replaceAll("^-+", "")
            .replaceAll("-+$", "");
        if (normalized.isEmpty()) {
            return "project";
        }
        return normalized.length() > MAX ? normalized.substring(0, MAX) : normalized;
    }

    public static String withSuffix(String slug, int n) {
        if (n <= 1) {
            return slug;
        }
        String suffix = "-" + n;
        int keep = Math.min(slug.length(), MAX - suffix.length());
        return slug.substring(0, keep) + suffix;
    }
}
