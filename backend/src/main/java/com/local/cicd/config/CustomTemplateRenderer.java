package com.local.cicd.config;

import com.local.cicd.variable.RenderedVariable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class CustomTemplateRenderer implements ConfigRenderer {

    @Override
    public String render(String template, List<RenderedVariable> variables) {
        if (template == null) {
            throw new ConfigRenderException("自定义模板内容不能为空");
        }
        Map<String, String> values = new HashMap<>();
        variables.forEach(v -> values.put(v.key(), v.value()));
        return PlaceholderTemplate.substitute(template, values);
    }
}
