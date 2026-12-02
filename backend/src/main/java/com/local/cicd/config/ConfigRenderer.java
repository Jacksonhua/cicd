package com.local.cicd.config;

import com.local.cicd.variable.RenderedVariable;
import java.util.List;

public interface ConfigRenderer {
    String render(String template, List<RenderedVariable> variables);
}
