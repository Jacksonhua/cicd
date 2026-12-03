package com.local.cicd.pipeline.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.local.cicd.build.StageStatus;
import com.local.cicd.docker.DockerException;
import com.local.cicd.docker.DockerService;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.StageResult;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.registry.Registry;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.registry.RegistryService;
import com.local.cicd.support.DockerStub;
import com.local.cicd.support.StageContexts;
import com.local.cicd.support.StageTestLog;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PushStageTest {

    private static final long REGISTRY_ID = 7L;
    private static final String PASSWORD = "S3cret-Passw0rd";

    private DockerService docker(DockerStub stub) {
        return new DockerService(new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, stub.executable())));
    }

    private Project project(Long registryId) {
        Project p = new Project();
        p.setName("Demo");
        p.setSlug("demo");
        p.setRepoUrl("https://example.com/demo.git");
        p.setRegistryId(registryId);
        return p;
    }

    private ResolvedProjectSettings settings() {
        return new ResolvedProjectSettings("demo", "main", "mvn -B clean package",
            "target/*.jar", null, "Dockerfile", "docker-compose.yml",
            "registry.example.com/team/demo", true, true, "prod");
    }

    private RegistryRepository registryRepository() {
        Registry registry = new Registry();
        registry.setName("main");
        registry.setHost("registry.example.com");
        registry.setNamespace("team");
        registry.setUsername("bob");
        registry.setPasswordEnc("v1:encrypted-placeholder");
        RegistryRepository repository = mock(RegistryRepository.class);
        when(repository.findById(REGISTRY_ID)).thenReturn(Optional.of(registry));
        return repository;
    }

    private RegistryService registryService() {
        RegistryService service = mock(RegistryService.class);
        when(service.loadPassword(REGISTRY_ID)).thenReturn(PASSWORD);
        return service;
    }

    private BuildContext context(Project project, Path workspace, String imageRef) {
        BuildContext ctx = StageContexts.image(workspace, project, settings(),
            "v1.2.0-261201-01", new StageTestLog());
        ctx.setImageRef(imageRef);
        return ctx;
    }

    @Test
    void skipsWhenRegistryIsNotConfigured(@TempDir Path workspace) throws Exception {
        try (DockerStub stub = DockerStub.create()) {
            BuildContext ctx = context(project(null), workspace,
                "demo:v1.2.0-261201-01");

            StageResult result = new PushStage(docker(stub), registryService(), registryRepository())
                .run(ctx);

            assertThat(result.status()).isEqualTo(StageStatus.SKIPPED);
            assertThat(stub.invocations()).isEmpty();
        }
    }

    @Test
    void logsInBeforePushing(@TempDir Path workspace) throws Exception {
        try (DockerStub stub = DockerStub.create()) {
            BuildContext ctx = context(project(REGISTRY_ID), workspace,
                "registry.example.com/team/demo:v1.2.0-261201-01");

            StageResult result = new PushStage(docker(stub), registryService(), registryRepository())
                .run(ctx);

            assertThat(result.status()).isEqualTo(StageStatus.SUCCESS);
            assertThat(stub.invocations()).hasSize(2);
            assertThat(stub.invocations().get(0)).containsExactly(
                "login", "registry.example.com", "-u", "bob", "--password-stdin");
            assertThat(stub.invocations().get(1)).containsExactly(
                "push", "registry.example.com/team/demo:v1.2.0-261201-01");
            assertThat(stub.flatArgv()).doesNotContain(PASSWORD);
            assertThat(stub.stdinValues()).containsExactly(PASSWORD);
        }
    }

    @Test
    void passwordNeverReachesArgvNorBuildLog(@TempDir Path workspace) throws Exception {
        try (DockerStub stub = DockerStub.create()) {
            StageTestLog log = new StageTestLog();
            BuildContext ctx = StageContexts.image(workspace, project(REGISTRY_ID), settings(),
                "v1.2.0-261201-01", log);
            ctx.setImageRef("registry.example.com/team/demo:v1.2.0-261201-01");

            new PushStage(docker(stub), registryService(), registryRepository()).run(ctx);

            assertThat(log.text()).doesNotContain(PASSWORD);
            assertThat(stub.flatArgv()).doesNotContain(PASSWORD);
        }
    }

    @Test
    void failsAndBlocksDeployWhenPushIsDenied(@TempDir Path workspace) {
        try (DockerStub stub = DockerStub.create().failOnPush()) {
            BuildContext ctx = context(project(REGISTRY_ID), workspace,
                "registry.example.com/team/demo:v1.2.0-261201-01");

            assertThatThrownBy(() -> new PushStage(docker(stub), registryService(), registryRepository())
                .run(ctx))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("docker push")
                .hasMessageContaining("denied");

            assertThat(stub.invocations()).hasSize(2);
            assertThat(ctx.getImageRef()).isNotNull();
        }
    }

    @Test
    void failsWithoutPushWhenLoginIsRejected(@TempDir Path workspace) {
        try (DockerStub stub = DockerStub.create().failOnLogin()) {
            BuildContext ctx = context(project(REGISTRY_ID), workspace,
                "registry.example.com/team/demo:v1.2.0-261201-01");

            assertThatThrownBy(() -> new PushStage(docker(stub), registryService(), registryRepository())
                .run(ctx))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("docker login");

            assertThat(stub.invocations()).hasSize(1);
            assertThat(stub.flatArgv()).doesNotContain("push");
        }
    }

    @Test
    void failsWhenImageRefIsMissing(@TempDir Path workspace) {
        try (DockerStub stub = DockerStub.create()) {
            BuildContext ctx = context(project(REGISTRY_ID), workspace, null);

            assertThatThrownBy(() -> new PushStage(docker(stub), registryService(), registryRepository())
                .run(ctx))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("imageRef");

            assertThat(stub.invocations()).isEmpty();
        }
    }
}
