package com.local.cicd.project;

import com.local.cicd.common.ApiException;
import com.local.cicd.common.Slug;
import com.local.cicd.project.dto.ProjectRequest;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {

    private final ProjectRepository repository;

    public ProjectService(ProjectRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public Project create(ProjectRequest request) {
        Project project = new Project();
        project.setSlug(uniqueSlug(Slug.from(request.name())));
        apply(project, request);
        return repository.save(project);
    }

    @Transactional
    public Project update(long id, ProjectRequest request) {
        Project project = get(id);
        apply(project, request);
        return repository.save(project);
    }

    @Transactional(readOnly = true)
    public Project get(long id) {
        return repository.findById(id)
            .orElseThrow(() -> ApiException.notFound("PROJECT_NOT_FOUND", "项目不存在: " + id));
    }

    @Transactional(readOnly = true)
    public List<Project> list() {
        return repository.findAll();
    }

    @Transactional
    public void delete(long id) {
        repository.delete(get(id));
    }

    private String uniqueSlug(String base) {
        String candidate = base;
        int n = 1;
        while (repository.existsBySlug(candidate)) {
            n++;
            candidate = Slug.withSuffix(base, n);
        }
        return candidate;
    }

    private void apply(Project p, ProjectRequest r) {
        p.setName(r.name());
        p.setRepoUrl(r.repoUrl());
        p.setGitCredentialId(r.gitCredentialId());
        p.setDefaultBranch(r.defaultBranch());
        p.setModulePath(r.modulePath());
        p.setBuildCommand(r.buildCommand());
        p.setJarGlob(r.jarGlob());
        p.setTagPushEnabled(r.tagPushEnabled());
        p.setRegistryId(r.registryId());
        p.setImageName(r.imageName());
        p.setDockerfileMode(r.dockerfileMode());
        p.setDockerfileContent(r.dockerfileContent());
        p.setDockerfilePath(r.dockerfilePath());
        p.setComposeMode(r.composeMode());
        p.setComposeContent(r.composeContent());
        p.setComposePath(r.composePath());
        p.setDeployEnabled(r.deployEnabled());
        p.setEnvName(r.envName());
    }
}
