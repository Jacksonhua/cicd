package com.local.cicd.config;

import com.local.cicd.config.dto.ConfigOutputRequest;
import com.local.cicd.config.dto.ConfigOutputResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/config-outputs")
public class ConfigOutputController {

    private final ConfigOutputService service;

    public ConfigOutputController(ConfigOutputService service) {
        this.service = service;
    }

    @GetMapping
    public List<ConfigOutputResponse> list(@PathVariable long projectId) {
        return service.list(projectId).stream().map(ConfigOutputResponse::from).toList();
    }

    @PostMapping
    public ResponseEntity<ConfigOutputResponse> create(
            @PathVariable long projectId,
            @Valid @RequestBody ConfigOutputRequest request) {
        ConfigOutput created = service.create(projectId, request);
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(ConfigOutputResponse.from(created));
    }

    @PutMapping("/{id}")
    public ConfigOutputResponse update(@PathVariable long projectId,
                                       @PathVariable long id,
                                       @Valid @RequestBody ConfigOutputRequest request) {
        return ConfigOutputResponse.from(service.update(projectId, id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long projectId, @PathVariable long id) {
        service.delete(projectId, id);
        return ResponseEntity.noContent().build();
    }
}
