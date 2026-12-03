package com.local.cicd.pipeline.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.local.cicd.docker.DockerException;
import com.local.cicd.docker.DockerService;
import com.local.cicd.docker.DockerfileMaterializer;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.registry.Registry;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.registry.RegistryService;
import com.local.cicd.support.DockerStub;
import com.local.cicd.support.StageContexts;
import com.local.cicd.support.StageTestLog;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImagePushChainTest {

    private static final long REGISTRY_ID = 7L;
    private static final String PASSWORD = "S3cret-Passw0rd";
    private static final String TAG = "v2.1.0-261201-02";
    private static final String IMAGE_REPO = "registry.example.com/team/demo";

    private DockerService docker(DockerStub stub) {
        return new DockerService(new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, stub.executable())));
    }

    private Project project() {
        Project p = new Project();
        p.setName("Demo");
        p.setSlug("demo");
        p.setRepoUrl("https://example.com/demo.git");
        p.setRegistryId(REGISTRY_ID);
        return p;
    }

    private ResolvedProjectSettings settings() {
        return new ResolvedProjectSettings("demo", "main", "mvn -B clean package",
            "target/*.jar", null, "Dockerfile", "docker-compose.yml", IMAGE_REPO, true, true, "prod");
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

    private Path workspace(Path root) throws Exception {
        Files.createDirectories(root.resolve("target"));
        Files.writeString(root.resolve("target/app.jar"), "fake-jar", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("Dockerfile"),
            "FROM eclipse-temurin:17-jre\nCOPY target/app.jar app.jar\n", StandardCharsets.UTF_8);
        return root;
    }

    @Test
    void runsImageThenPushWithConsistentTag(@TempDir Path root) throws Exception {
        try (DockerStub stub = DockerStub.create()) {
            Path workspace = workspace(root);
            StageTestLog log = new StageTestLog();
            BuildContext ctx = StageContexts.image(workspace, project(), settings(), TAG, log);

            ImageStage image = new ImageStage(docker(stub), new DockerfileMaterializer());
            image.run(ctx);
            new PushStage(docker(stub), registryService(), registryRepository()).run(ctx);

            String imageRef = IMAGE_REPO + ":" + TAG;
            List<List<String>> calls = stub.invocations();
            assertThat(calls).hasSize(4);
            assertThat(calls.get(0)).startsWith("version", "--format");
            assertThat(calls.get(1)).containsExactly(
                "build", "-t", imageRef, "-f", workspace.resolve("Dockerfile").toString(), ".");
            assertThat(calls.get(2)).startsWith("login", "registry.example.com");
            assertThat(calls.get(3)).containsExactly("push", imageRef);

            assertThat(ctx.getImageRef()).isEqualTo(imageRef);
            assertThat(stub.stdinValues()).containsExactly(PASSWORD);
            assertThat(stub.flatArgv()).doesNotContain(PASSWORD);
            assertThat(log.text()).doesNotContain(PASSWORD);
        }
    }

    @Test
    void pushFailureKeepsImageRefForRetry(@TempDir Path root) throws Exception {
        try (DockerStub stub = DockerStub.create().failOnPush()) {
            Path workspace = workspace(root);
            BuildContext ctx = StageContexts.image(workspace, project(), settings(), TAG, new StageTestLog());

            new ImageStage(docker(stub), new DockerfileMaterializer()).run(ctx);

            assertThatThrownBy(() -> new PushStage(docker(stub), registryService(), registryRepository())
                .run(ctx))
                .isInstanceOf(DockerException.class)
                .hasMessageContaining("denied");

            assertThat(ctx.getImageRef()).isEqualTo(IMAGE_REPO + ":" + TAG);
        }
    }
}
