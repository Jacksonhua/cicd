package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.build.dto.RetagResponse;
import com.local.cicd.common.ApiException;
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

    private long project(String name, String repoUrl) {
        return projectService.create(new ProjectRequest(name, repoUrl, null, "main",
            null, null, null, false, null, null, null, null, null, null, null, null,
            false, null)).getId();
    }

    @Test
    void retagsTaggedBuildWithoutThrowing() throws Exception {
        try (GitFixture fixture = GitFixture.create("2.4.0")) {
            long projectId = project("Retag Push", fixture.remote.toString());
            long buildId = buildService.create(projectId, BuildRequest.empty()).getId();
            String tag = "v2.4.0-261203-01";
            buildService.applyArtifacts(buildId, null, fixture.headSha(), null, tag, null, null);

            RetagResponse response = retagService.retag(buildId);

            assertThat(response.tag()).isEqualTo(tag);
            assertThat(response.status()).isIn("PUSHED", "SKIPPED");
        }
    }

    @Test
    void retagUntaggedBuildFailsWithBuildNotTagged() {
        long projectId = project("Retag None", "https://example.com/retag-none.git");
        long buildId = buildService.create(projectId, BuildRequest.empty()).getId();

        ApiException exception = catchThrowableOfType(
            () -> retagService.retag(buildId), ApiException.class);

        assertThat(exception).isNotNull();
        assertThat(exception.code()).isEqualTo("BUILD_NOT_TAGGED");
    }
}
