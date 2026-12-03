package com.local.cicd.config;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {{key}} 平台替换。只认双花括号；${KEY} 是 compose / shell 的语法，原样保留。
 */
public final class PlaceholderTemplate {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([^}]+?)\\s*}}");

    private PlaceholderTemplate() {
    }

    public static String substitute(String template, Map<String, String> values) {
        if (template == null) {
            throw new ConfigRenderException("模板内容不能为空");
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            if (!values.containsKey(key)) {
                throw new ConfigRenderException("模板引用了未定义的变量: " + key);
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(values.get(key)));
        }
        matcher.appendTail(out);
        return out.toString();
    }
}
