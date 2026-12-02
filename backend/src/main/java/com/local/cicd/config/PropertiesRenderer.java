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
        return raw.replace("\\", "\\\\")
            .replace("\n", "\\n")
            .replace("\r", "\\r");
    }
}
