package com.local.cicd.build;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

class BuildControllerIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    BuildService buildService;

    @Autowired
    ProjectService projectService;

    private long project(String slug) {
        return projectService.create(new ProjectRequest(slug,
            "https://example.com/" + slug + ".git", null, "main", null, null, null,
            false, null, null, null, null, null, null, null, null, false, null)).getId();
    }

    private long build(long projectId) {
        return buildService.create(projectId, BuildRequest.empty()).getId();
    }

    @Test
    void createsBuildWithSequentialNumbersAndSevenPendingStages() throws Exception {
        long projectId = project("svc-http");

        mvc.perform(post("/api/projects/" + projectId + "/builds"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.buildNo").value(1))
            .andExpect(jsonPath("$.status").value("QUEUED"))
            .andExpect(jsonPath("$.stages.length()").value(7))
            .andExpect(jsonPath("$.stages[*].status", everyItem(is("PENDING"))));

        mvc.perform(post("/api/projects/" + projectId + "/builds"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.buildNo").value(2));
    }

    @Test
    void rejectsSecondBuildWhileOneIsRunning() throws Exception {
        long projectId = project("svc-running");
        long running = build(projectId);
        buildService.startRunning(running);

        mvc.perform(post("/api/projects/" + projectId + "/builds"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("BUILD_ALREADY_RUNNING"));
    }

    @Test
    void cancelsQueuedBuildAndSkipsAllStages() throws Exception {
        long projectId = project("svc-cancel");
        long id = build(projectId);

        mvc.perform(post("/api/builds/" + id + "/cancel"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("CANCELLED"))
            .andExpect(jsonPath("$.stages.length()").value(7))
            .andExpect(jsonPath("$.stages[*].status", everyItem(is("SKIPPED"))));
    }

    @Test
    void listsBuildsWithPagingAndEmptyStages() throws Exception {
        long projectId = project("svc-list");
        build(projectId);
        build(projectId);

        mvc.perform(get("/api/builds")
                .param("projectId", String.valueOf(projectId))
                .param("status", "QUEUED")
                .param("page", "0")
                .param("size", "20"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.content.length()").value(2))
            .andExpect(jsonPath("$.content[0].buildNo").value(2))
            .andExpect(jsonPath("$.content[0].projectSlug").value("svc-list"))
            .andExpect(jsonPath("$.content[0].status").value("QUEUED"))
            .andExpect(jsonPath("$.content[0].stages.length()").value(0));
    }

    @Test
    void returnsFullDetailWithSevenStages() throws Exception {
        long projectId = project("svc-detail");
        long id = build(projectId);
        Path logFile = Files.createTempFile("svc-detail", ".log");

        buildService.startRunning(id);
        buildService.attachLog(id, logFile);
        buildService.applyArtifacts(id, "1.2.3", "abcdef", "init",
            "v1.2.3-261203-01", "svc-detail:v1.2.3-261203-01", "target/app.jar");
        buildService.completeBuild(id, BuildStatus.SUCCESS, null, null);

        mvc.perform(get("/api/builds/" + id))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(id))
            .andExpect(jsonPath("$.projectId").value(projectId))
            .andExpect(jsonPath("$.projectSlug").value("svc-detail"))
            .andExpect(jsonPath("$.buildNo").value(1))
            .andExpect(jsonPath("$.status").value("SUCCESS"))
            .andExpect(jsonPath("$.triggerType").value("MANUAL"))
            .andExpect(jsonPath("$.triggerBy").value("manual"))
            .andExpect(jsonPath("$.branch").value("main"))
            .andExpect(jsonPath("$.commitSha").value("abcdef"))
            .andExpect(jsonPath("$.commitSubject").value("init"))
            .andExpect(jsonPath("$.pomVersion").value("1.2.3"))
            .andExpect(jsonPath("$.tagName").value("v1.2.3-261203-01"))
            .andExpect(jsonPath("$.imageRef").value("svc-detail:v1.2.3-261203-01"))
            .andExpect(jsonPath("$.logPath").value(logFile.toString()))
            .andExpect(jsonPath("$.startedAt").exists())
            .andExpect(jsonPath("$.finishedAt").exists())
            .andExpect(jsonPath("$.durationMs").exists())
            .andExpect(jsonPath("$.stages.length()").value(7));
    }

    @Test
    void returnsSevenStageResponses() throws Exception {
        long projectId = project("svc-stages");
        long id = build(projectId);

        mvc.perform(get("/api/builds/" + id + "/stages"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(7))
            .andExpect(jsonPath("$[0].stage").value("CLONE"))
            .andExpect(jsonPath("$[0].status").value("PENDING"))
            .andExpect(jsonPath("$[6].stage").value("DEPLOY"))
            .andExpect(jsonPath("$[*].status", everyItem(is("PENDING"))));
    }

    @Test
    void logReturnsNotFoundWhenNoLogAttached() throws Exception {
        long projectId = project("svc-log");
        long id = build(projectId);

        mvc.perform(get("/api/builds/" + id + "/log"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("BUILD_LOG_NOT_FOUND"));
    }

    @Test
    void retagUntaggedBuildReportsFailedWith200() throws Exception {
        long projectId = project("svc-retag");
        long id = build(projectId);

        mvc.perform(post("/api/builds/" + id + "/retag"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("FAILED"))
            .andExpect(jsonPath("$.message").value(
                org.hamcrest.Matchers.containsString("没有 tag")));
    }

    @Test
    void getsBuildByProjectScopedNumber() throws Exception {
        long projectId = project("svc-by-no");
        long otherId = project("svc-by-no-other");
        build(projectId);
        long second = build(projectId);
        build(otherId);

        // /projects/{id}/builds/2 必须解析成"该项目的 #2"，而不是全局 id=2
        mvc.perform(get("/api/projects/" + projectId + "/builds/2"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(second))
            .andExpect(jsonPath("$.projectId").value(projectId))
            .andExpect(jsonPath("$.buildNo").value(2));

        // 构建号不跨项目：别的项目没跑过 #2，就是 404
        mvc.perform(get("/api/projects/" + otherId + "/builds/2"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("BUILD_NOT_FOUND"));
    }

    @Test
    void getMissingBuildReturnsNotFound() throws Exception {
        mvc.perform(get("/api/builds/999999"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("BUILD_NOT_FOUND"));
    }
}
