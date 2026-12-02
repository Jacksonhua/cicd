package com.local.cicd.registry;

import com.local.cicd.registry.dto.CredentialRequest;
import com.local.cicd.registry.dto.CredentialResponse;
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
@RequestMapping("/api/credentials")
public class CredentialController {

    private final CredentialService service;

    public CredentialController(CredentialService service) {
        this.service = service;
    }

    @GetMapping
    public List<CredentialResponse> list() {
        return service.list().stream().map(CredentialResponse::from).toList();
    }

    @PostMapping
    public ResponseEntity<CredentialResponse> create(@Valid @RequestBody CredentialRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(CredentialResponse.from(service.create(request)));
    }

    @PutMapping("/{id}")
    public CredentialResponse update(@PathVariable long id,
                                     @Valid @RequestBody CredentialRequest request) {
        return CredentialResponse.from(service.update(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
