package com.local.cicd.build;

import com.local.cicd.build.dto.RetagResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/builds/{id}/retag")
public class RetagController {

    private final RetagService service;

    public RetagController(RetagService service) {
        this.service = service;
    }

    @PostMapping
    public RetagResponse retag(@PathVariable long id) {
        return service.retag(id);
    }
}
