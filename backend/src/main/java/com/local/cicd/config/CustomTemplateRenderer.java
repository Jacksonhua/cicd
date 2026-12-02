package com.local.cicd.config;

import com.local.cicd.variable.RenderedVariable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class CustomTemplateRenderer implements ConfigRenderer {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([^}]+?)\\s*}}");

    @Override
    public String render(String template, List<RenderedVariable> variables) {
        if (template == null) {
            throw new ConfigRenderException("自定义模板内容不能为空");
        }
        Map<String, String> values = new HashMap<>();
        variables.forEach(v -> values.put(v.key(), v.value()));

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
