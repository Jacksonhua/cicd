package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.build.dto.RetagResponse;
import com.local.cicd.git.GitAuth;
import com.local.cicd.git.GitService;
import com.local.cicd.git.PushStatus;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.support.GitFixture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RetagServiceIT extends AbstractIntegrationTest {

    @Autowired
    BuildService buildService;

    @Autowired
    ProjectService projectService;

    @Autowired
    RetagService retagService;

    @Autowired
    GitService gitService;

    private long project(String name, String repoUrl) {
        return projectService.create(new ProjectRequest(name, repoUrl, null, "main",
            null, null, null, false, null, null, null, null, null, null, null, null,
            false, null)).getId();
    }

    @Test
    void retagsTaggedBuildFromMirror() throws Exception {
        try (GitFixture fixture = GitFixture.create("2.4.0")) {
            long projectId = project("Retag Push", fixture.remote.toString());
            long buildId = buildService.create(projectId, BuildRequest.empty()).getId();
            Build build = buildService.get(buildId);
            Project project = projectService.get(projectId);

            // 重推从永久镜像出发；先模拟一次构建把镜像建出来
            gitService.prepareWorkspace(build.getBuildNo(), project.getSlug(),
                project.getRepoUrl(), "main", null, GitAuth.none());

            String tag = "v2.4.0-261203-01";
            buildService.applyArtifacts(buildId, null, fixture.headSha(), null, tag, null, null);

            RetagResponse response = retagService.retag(buildId);

            assertThat(response.tag()).isEqualTo(tag);
            assertThat(response.status()).isEqualTo(PushStatus.PUSHED);
        }
    }

    @Test
    void retagUntaggedBuildReportsFailedWithoutThrowing() {
        long projectId = project("Retag None", "https://example.com/retag-none.git");
        long buildId = buildService.create(projectId, BuildRequest.empty()).getId();

        RetagResponse response = retagService.retag(buildId);

        assertThat(response.status()).isEqualTo(PushStatus.FAILED);
        assertThat(response.message()).contains("没有 tag");
    }
}
