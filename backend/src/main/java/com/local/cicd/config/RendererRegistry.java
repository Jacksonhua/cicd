package com.local.cicd.config;

import java.util.EnumMap;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class RendererRegistry {

    private final Map<ConfigFormat, ConfigRenderer> renderers = new EnumMap<>(ConfigFormat.class);

    public RendererRegistry() {
        renderers.put(ConfigFormat.ENV, new EnvRenderer());
        renderers.put(ConfigFormat.PROPERTIES, new PropertiesRenderer());
        renderers.put(ConfigFormat.YML, new YamlRenderer());
        renderers.put(ConfigFormat.CUSTOM, new CustomTemplateRenderer());
    }

    public ConfigRenderer rendererFor(ConfigFormat format) {
        ConfigRenderer renderer = renderers.get(format);
        if (renderer == null) {
            throw new ConfigRenderException("不支持的配置格式: " + format);
        }
        return renderer;
    }
}
