package com.local.cicd.config;

import com.local.cicd.config.dto.PreviewResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/preview")
public class PreviewController {

    private final ConfigPreviewService service;

    public PreviewController(ConfigPreviewService service) {
        this.service = service;
    }

    @GetMapping
    public PreviewResponse preview(@PathVariable long projectId) {
        return service.preview(projectId);
    }
}
