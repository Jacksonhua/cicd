package com.local.cicd.build;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.git.GitException;
import com.local.cicd.git.GitService;
import com.local.cicd.git.PushStatus;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import com.local.cicd.support.AbstractIntegrationTest;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

class RetagControllerIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    @MockBean
    BuildRepository builds;

    @MockBean
    ProjectRepository projects;

    @MockBean
    GitService gitService;

    @BeforeEach
    void setUp() {
        reset(builds, projects, gitService);

        Project project = new Project();
        project.setId(1L);
        project.setName("Retag Demo");
        project.setSlug("retag-demo");
        project.setRepoUrl("https://example.com/retag.git");
        when(projects.findById(1L)).thenReturn(Optional.of(project));
    }

    private Build buildWithTag() {
        Build build = mock(Build.class);
        when(build.getId()).thenReturn(42L);
        when(build.getProjectId()).thenReturn(1L);
        when(build.getBuildNo()).thenReturn(5);
        when(build.getTagName()).thenReturn("v1.2.0-261201-01");
        when(build.getImageRef()).thenReturn("shop:1.2.0");
        when(build.getCommitSha()).thenReturn("9f1c2b3d4e5f60718293a4b5c6d7e8f901234567");
        return build;
    }

    @Test
    void returns404ForUnknownBuild() throws Exception {
        when(builds.findById(999L)).thenReturn(Optional.empty());

        mvc.perform(post("/api/builds/999/retag"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("BUILD_NOT_FOUND"));
    }

    @Test
    void reportsPushedAs200() throws Exception {
        Build build = buildWithTag();
        when(builds.findById(42L)).thenReturn(Optional.of(build));
        when(gitService.repushTag(anyString(), anyString(), anyString(), anyString(),
            anyString(), any())).thenReturn(PushStatus.PUSHED);

        mvc.perform(post("/api/builds/42/retag"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tag").value("v1.2.0-261201-01"))
            .andExpect(jsonPath("$.status").value("PUSHED"))
            .andExpect(jsonPath("$.message").value("已推送"));
    }

    @Test
    void reportsFailedAs200InsteadOfThrowing() throws Exception {
        Build build = buildWithTag();
        when(builds.findById(42L)).thenReturn(Optional.of(build));
        when(gitService.repushTag(anyString(), anyString(), anyString(), anyString(),
            anyString(), any())).thenThrow(new GitException("推送 tag 失败: 保护分支"));

        mvc.perform(post("/api/builds/42/retag"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tag").value("v1.2.0-261201-01"))
            .andExpect(jsonPath("$.status").value("FAILED"))
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("保护分支")));
    }

    @Test
    void reportsFailedWhenBuildHasNoTag() throws Exception {
        Build build = mock(Build.class);
        when(build.getTagName()).thenReturn(null);
        when(builds.findById(42L)).thenReturn(Optional.of(build));

        mvc.perform(post("/api/builds/42/retag"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("FAILED"))
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("没有 tag")));
    }
}
