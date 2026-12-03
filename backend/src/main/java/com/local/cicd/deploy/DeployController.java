package com.local.cicd.deploy;

import com.local.cicd.deploy.dto.DeployRecordResponse;
import com.local.cicd.deploy.dto.RedeployRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/deploys")
public class DeployController {

    private final DeployRecordService records;
    private final RedeployService redeployService;

    public DeployController(DeployRecordService records, RedeployService redeployService) {
        this.records = records;
        this.redeployService = redeployService;
    }

    @GetMapping
    public List<DeployRecordResponse> list(@PathVariable long projectId) {
        return records.list(projectId).stream().map(DeployRecordResponse::from).toList();
    }

    @PostMapping
    public ResponseEntity<DeployRecordResponse> redeploy(
            @PathVariable long projectId,
            @Valid @RequestBody RedeployRequest request) {
        DeployRecord record = redeployService.redeploy(projectId, request.buildId());
        return ResponseEntity.accepted().body(DeployRecordResponse.from(record));
    }
}
