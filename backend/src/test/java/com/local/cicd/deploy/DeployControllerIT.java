package com.local.cicd.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.project.ComposeMode;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.support.BuildFixture;
import com.local.cicd.support.ComposeDockerStub;
import com.local.cicd.variable.VariableService;
import com.local.cicd.variable.dto.VariableRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

class DeployControllerIT extends AbstractIntegrationTest {

    private static final Path HOME = tempDir();
    private static final ComposeDockerStub STUB = ComposeDockerStub.ok(HOME.resolve("bin"));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("cicd.home", HOME::toString);
        registry.add("cicd.tools.docker", STUB::executable);
    }

    private static Path tempDir() {
        try {
            return Files.createTempDirectory("cicd-m5-");
        } catch (IOException e) {
            throw new IllegalStateException("无法创建测试目录", e);
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ProjectService projectService;

    @Autowired
    VariableService variableService;

    @Autowired
    DeployRecordRepository deployRecordRepository;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void resetStub() throws IOException {
        Files.deleteIfExists(STUB.argvLog());
    }

    private Project createProject(String name) {
        return projectService.create(new ProjectRequest(
            name, "https://example.com/demo.git", null, "main", null, null, null,
            false, null, null, null, null, null,
            ComposeMode.OVERRIDE, "services:\n  web:\n    image: ${IMAGE_REF}\n", null, true, null));
    }

    @Test
    void redeploysHistoricalImageAndWritesMaskedRecord() throws Exception {
        Project project = createProject("Redeploy Demo");
        variableService.upsert(project.getId(),
            new VariableRequest("spring.datasource.password", "db-pass", true, null));
        long buildId = BuildFixture.insert(jdbc, project.getId(), 7L, "demo:v1.0.0-000101-07");

        mvc.perform(post("/api/projects/" + project.getId() + "/deploys")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"buildId\":" + buildId + "}"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.buildId").value(buildId))
            .andExpect(jsonPath("$.imageRef").value("demo:v1.0.0-000101-07"))
            .andExpect(jsonPath("$.status").value("SUCCESS"));

        Path deployDir = HOME.resolve("deploy").resolve(project.getSlug());
        assertThat(Files.readString(deployDir.resolve("docker-compose.yml")))
            .contains("image: ${IMAGE_REF}");
        assertThat(Files.readString(deployDir.resolve(".env")))
            .contains("SPRING_PROFILES_ACTIVE=prod")
            .contains("SPRING_DATASOURCE_PASSWORD=db-pass");
        assertThat(STUB.args()).containsExactly(
            "compose -p " + project.getSlug() + " config -q",
            "compose -p " + project.getSlug() + " up -d --remove-orphans");

        DeployRecord record = deployRecordRepository
            .findByProjectIdOrderByIdDesc(project.getId()).get(0);
        assertThat(record.getStatus()).isEqualTo(DeployStatus.SUCCESS);
        assertThat(record.getConfigSnapshot()).contains("********").doesNotContain("db-pass");

        mvc.perform(get("/api/projects/" + project.getId() + "/deploys"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].imageRef").value("demo:v1.0.0-000101-07"))
            .andExpect(jsonPath("$[0].hasSnapshots").value(true))
            .andExpect(jsonPath("$[0].configSnapshot").doesNotExist());
    }

    @Test
    void rejectsUnknownBuild() throws Exception {
        Project project = createProject("Redeploy Unknown");

        mvc.perform(post("/api/projects/" + project.getId() + "/deploys")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"buildId\":999999}"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("BUILD_NOT_FOUND"));

        assertThat(STUB.calls()).isEmpty();
    }

    @Test
    void rejectsBuildWithoutImage() throws Exception {
        Project project = createProject("Redeploy NoImage");
        long buildId = BuildFixture.insert(jdbc, project.getId(), 8L, null);

        mvc.perform(post("/api/projects/" + project.getId() + "/deploys")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"buildId\":" + buildId + "}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("PREFLIGHT_FAILED"));

        assertThat(STUB.calls()).isEmpty();
    }

    @Test
    void rejectsBuildOfAnotherProject() throws Exception {
        Project owner = createProject("Redeploy Owner");
        Project other = createProject("Redeploy Other");
        long buildId = BuildFixture.insert(jdbc, owner.getId(), 9L, "owner:1");

        mvc.perform(post("/api/projects/" + other.getId() + "/deploys")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"buildId\":" + buildId + "}"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("BUILD_NOT_FOUND"));
    }

    @Test
    void listsDeploysOnlyForExistingProject() throws Exception {
        mvc.perform(get("/api/projects/999999/deploys"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("PROJECT_NOT_FOUND"));
    }

    @Test
    void returnsEmptyListForProjectWithoutDeploys() throws Exception {
        Project project = createProject("Redeploy Empty");

        mvc.perform(get("/api/projects/" + project.getId() + "/deploys"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));
    }
}
