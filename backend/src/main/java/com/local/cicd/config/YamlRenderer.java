package com.local.cicd.config;

import com.local.cicd.variable.RenderedVariable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

public class YamlRenderer implements ConfigRenderer {

    @Override
    public String render(String template, List<RenderedVariable> variables) {
        Map<String, Object> root = new LinkedHashMap<>();
        variables.stream()
            .sorted((a, b) -> a.key().compareTo(b.key()))
            .forEach(v -> put(root, v.key().split("\\."), v.value(), v.key()));
        return dump(root);
    }

    @SuppressWarnings("unchecked")
    private static void put(Map<String, Object> node, String[] parts, String value, String fullKey) {
        for (int i = 0; i < parts.length - 1; i++) {
            Object existing = node.get(parts[i]);
            if (existing == null) {
                Map<String, Object> child = new TreeMap<>();
                node.put(parts[i], child);
                node = child;
            } else if (existing instanceof Map) {
                node = (Map<String, Object>) existing;
            } else {
                throw new ConfigRenderException(
                    "变量 key 层级冲突: " + fullKey + " 与 " + String.join(".", parts) + " 冲突");
            }
        }
        String leaf = parts[parts.length - 1];
        if (node.get(leaf) instanceof Map) {
            throw new ConfigRenderException("变量 key 层级冲突: " + fullKey + " 已是父节点");
        }
        node.put(leaf, value);
    }

    private static String dump(Map<String, Object> root) {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setIndent(2);
        options.setPrettyFlow(true);
        options.setSplitLines(false);
        return new Yaml(options).dump(root);
    }
}
