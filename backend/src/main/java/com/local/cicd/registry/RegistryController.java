package com.local.cicd.registry;

import com.local.cicd.registry.dto.RegistryRequest;
import com.local.cicd.registry.dto.RegistryResponse;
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
@RequestMapping("/api/registries")
public class RegistryController {

    private final RegistryService service;

    public RegistryController(RegistryService service) {
        this.service = service;
    }

    @GetMapping
    public List<RegistryResponse> list() {
        return service.list().stream().map(RegistryResponse::from).toList();
    }

    @PostMapping
    public ResponseEntity<RegistryResponse> create(@Valid @RequestBody RegistryRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(RegistryResponse.from(service.create(request)));
    }

    @PutMapping("/{id}")
    public RegistryResponse update(@PathVariable long id,
                                   @Valid @RequestBody RegistryRequest request) {
        return RegistryResponse.from(service.update(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
