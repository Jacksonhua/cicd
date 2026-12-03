package com.local.cicd.settings;

import com.local.cicd.settings.dto.SettingsRequest;
import com.local.cicd.settings.dto.SettingsResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/settings")
public class SettingsController {

    private final SettingsService service;

    public SettingsController(SettingsService service) {
        this.service = service;
    }

    @GetMapping
    public SettingsResponse get() {
        return service.view();
    }

    /** PUT = 全量替换：省略的字段会被清空成"用约定"。 */
    @PutMapping
    public SettingsResponse put(@Valid @RequestBody SettingsRequest request) {
        return service.update(request);
    }
}
