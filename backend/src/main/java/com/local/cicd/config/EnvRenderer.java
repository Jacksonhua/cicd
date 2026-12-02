package com.local.cicd.config;

import com.local.cicd.variable.RenderedVariable;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public class EnvRenderer implements ConfigRenderer {

    private static final Pattern SAFE_VALUE = Pattern.compile("^[A-Za-z0-9_./:@+,=~-]*$");

    @Override
    public String render(String template, List<RenderedVariable> variables) {
        StringBuilder out = new StringBuilder();
        Set<String> seen = new HashSet<>();
        variables.stream()
            .sorted(Comparator.comparing(RenderedVariable::key))
            .forEach(v -> {
                String envKey = toEnvKey(v.key());
                if (!seen.add(envKey)) {
                    throw new ConfigRenderException(
                        "变量 key 转换后冲突: " + v.key() + " -> " + envKey);
                }
                out.append(envKey).append('=').append(quote(v.value())).append('\n');
            });
        return out.toString();
    }

    static String toEnvKey(String key) {
        return key.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "_");
    }

    private static String quote(String value) {
        if (SAFE_VALUE.matcher(value).matches()) {
            return value;
        }
        // compose 会解析 .env 里的 $ 做二次插值，必须写成 $$；双引号内同样生效
        // 换行必须转成字面量 \\n，否则多行值（证书/私钥/多行 JSON）的第二行会被当成新的 KEY=VALUE
        return "\"" + value.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("$", "$$")
            .replace("\r\n", "\\n")
            .replace("\n", "\\n")
            .replace("\r", "\\r") + "\"";
    }
}
