package com.local.cicd.deploy;

import com.local.cicd.project.ProjectService;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeployRecordService {

    private static final int MESSAGE_LIMIT = 2000;

    private final DeployRecordRepository repository;
    private final ProjectService projectService;

    public DeployRecordService(DeployRecordRepository repository, ProjectService projectService) {
        this.repository = repository;
        this.projectService = projectService;
    }

    @Transactional
    public DeployRecord start(long projectId, long buildId, String imageRef,
                              String configSnapshot, String composeSnapshot) {
        DeployRecord record = new DeployRecord();
        record.setProjectId(projectId);
        record.setBuildId(buildId);
        record.setImageRef(imageRef);
        record.setStatus(DeployStatus.PREPARED);
        record.setConfigSnapshot(configSnapshot);
        record.setComposeSnapshot(composeSnapshot);
        record.setCreatedAt(LocalDateTime.now());
        return repository.save(record);
    }

    @Transactional
    public DeployRecord finish(long projectId, long buildId, String imageRef,
                               DeployStatus status, String message) {
        DeployRecord record = repository
            .findTopByProjectIdAndBuildIdOrderByIdDesc(projectId, buildId)
            .orElseGet(() -> {
                DeployRecord created = new DeployRecord();
                created.setProjectId(projectId);
                created.setBuildId(buildId);
                created.setImageRef(imageRef);
                created.setCreatedAt(LocalDateTime.now());
                return created;
            });
        record.setStatus(status);
        record.setMessage(message == null
            ? null
            : (message.length() > MESSAGE_LIMIT ? message.substring(0, MESSAGE_LIMIT) : message));
        return repository.save(record);
    }

    @Transactional(readOnly = true)
    public List<DeployRecord> list(long projectId) {
        projectService.get(projectId);
        return repository.findByProjectIdOrderByIdDesc(projectId);
    }
}
