package com.local.cicd.config;

import com.local.cicd.variable.RenderedVariable;
import java.util.Comparator;
import java.util.List;

public class PropertiesRenderer implements ConfigRenderer {

    @Override
    public String render(String template, List<RenderedVariable> variables) {
        StringBuilder out = new StringBuilder();
        variables.stream()
            .sorted(Comparator.comparing(RenderedVariable::key))
            .forEach(v -> out.append(escape(v.key())).append('=')
                .append(escape(v.value())).append('\n'));
        return out.toString();
    }

    private static String escape(String raw) {
        StringBuilder out = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    // 值首字符若是空白，必须转义，否则 Properties loader 会在分隔符后吞掉它
                    if (i == 0 && (c == ' ' || c == '#' || c == '!')) {
                        out.append('\\');
                    }
                    out.append(c);
                }
            }
        }
        return out.toString();
    }
}
