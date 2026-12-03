package com.local.cicd.deploy;

import java.util.Locale;

/**
 * compose 的项目名只接受 [a-z0-9-_]（首字符必须是字母或数字）。
 * 正常 ASCII slug 原样返回，命令与设计稿完全一致；含非 ASCII 字符时才归一化。
 */
public final class ComposeNames {

    private static final int MAX = 63;

    private ComposeNames() {
    }

    public static String projectName(String slug) {
        String cleaned = slug == null
            ? ""
            : slug.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "-");
        cleaned = cleaned.replaceAll("^[^a-z0-9]+", "");
        if (cleaned.isEmpty()) {
            return "project-" + Integer.toHexString(String.valueOf(slug).hashCode());
        }
        return cleaned.length() > MAX ? cleaned.substring(0, MAX) : cleaned;
    }
}
