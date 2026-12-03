package com.local.cicd.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.git.GitService;
import com.local.cicd.git.PomVersionReader;
import com.local.cicd.git.PushStatus;
import com.local.cicd.git.TagSequenceStore;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.registry.CredentialService;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.support.GitFixture;
import com.local.cicd.support.TestProperties;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ReleaseTagWorkflowIT extends AbstractIntegrationTest {

    @Autowired
    ProjectService projectService;

    @Autowired
    ProjectSettingsResolver settingsResolver;

    @Autowired
    CredentialService credentialService;

    @Autowired
    TagSequenceStore tagSequenceStore;

    @Autowired
    RegistryRepository registryRepository;

    private GitService gitService(String home) {
        return new GitService(
            new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, null)),
            new PomVersionReader(),
            TestProperties.at(home));
    }

    @Test
    void clonesResolvesVersionAndCreatesTagTwice() throws Exception {
        try (GitFixture fixture = GitFixture.create("2.1.0")) {
            String home = Files.createTempDirectory("wf-home-").toString();
            GitService git = gitService(home);
            ReleaseTagWorkflow workflow = new ReleaseTagWorkflow(
                projectService, settingsResolver, credentialService,
                git, tagSequenceStore, registryRepository, TestProperties.at(home));

            long id = projectService.create(new ProjectRequest(
                "Workflow Demo", fixture.remote.toString(), null, "main", null, null, null,
                false, null, null, null, null, null, null, null, null, false, null)).getId();

            ReleaseTagWorkflow.WorkflowResult result = workflow.run(id, 1L, "main");

            assertThat(result.cloneResult().pomVersion()).isEqualTo("2.1.0");
            // v{pomVersion}-{yyMMdd}-{NN}；当天首次运行固定 -01
            assertThat(result.tag()).matches("v2\\.1\\.0-\\d{6}-01");
            // 项目关闭了 tag 推送：本地 tag 照建，但不应访问远端
            assertThat(result.pushStatus()).isEqualTo(PushStatus.SKIPPED);
            assertThat(result.pushMessage()).isNull();
            assertThat(git.listTags(result.cloneResult().workspace()))
                .containsExactly(result.tag());

            ReleaseTagWorkflow.WorkflowResult second = workflow.run(id, 2L, "main");

            // 同项目 + 同 pom 版本 + 同一天：序号必须递增到 02
            assertThat(second.tag()).isEqualTo(result.tag().replaceAll("-01$", "-02"));
            assertThat(second.pushStatus()).isEqualTo(PushStatus.SKIPPED);
        }
    }
}
