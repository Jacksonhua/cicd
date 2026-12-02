package com.local.cicd.variable;

import com.local.cicd.variable.dto.VariableRequest;
import com.local.cicd.variable.dto.VariableResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/variables")
public class VariableController {

    private final VariableService service;

    public VariableController(VariableService service) {
        this.service = service;
    }

    @GetMapping
    public List<VariableResponse> list(@PathVariable long projectId) {
        return service.list(projectId);
    }

    @PostMapping
    public VariableResponse upsert(@PathVariable long projectId,
                                   @Valid @RequestBody VariableRequest request) {
        return service.upsert(projectId, request);
    }

    @DeleteMapping("/{key}")
    public ResponseEntity<Void> delete(@PathVariable long projectId,
                                       @PathVariable String key) {
        service.delete(projectId, key);
        return ResponseEntity.noContent().build();
    }
}
