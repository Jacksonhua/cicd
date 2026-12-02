package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.support.GitFixture;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class GitServiceTest {

    private static final String KEY = "Y2ljZC10ZXN0LWtleS0wMTIzNDU2Nzg5YWJjZGVmZ2g=";

    private GitService service(Path home) {
        return new GitService(
            new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, null)),
            new PomVersionReader(),
            new CicdProperties(home.toString(), KEY));
    }

    @Test
    void clonesByBranchAndReadsPomVersion() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.4.2")) {
            Path home = Files.createTempDirectory("cicd-home-");
            GitService git = service(home);

            CloneResult result = git.prepareWorkspace(
                1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());

            assertThat(result.commitSha()).isEqualTo(fixture.headSha());
            assertThat(result.commitSubject()).isEqualTo("init fixture");
            assertThat(result.pomVersion()).isEqualTo("1.4.2");
            assertThat(Files.isRegularFile(result.workspace().resolve("pom.xml"))).isTrue();
            assertThat(result.workspace().toString()).contains("workspaces");
        }
    }

    @Test
    void reusesMirrorAndClonesSecondBuild() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            Path home = Files.createTempDirectory("cicd-home-");
            GitService git = service(home);

            git.prepareWorkspace(1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());

            Files.writeString(fixture.seed.resolve("marker.txt"), "second");
            fixture.exec(fixture.seed, "git", "add", ".");
            fixture.exec(fixture.seed, "git", "-c", "user.name=f", "-c", "user.email=f@l",
                "commit", "-m", "second");
            fixture.exec(fixture.seed, "git", "push");

            CloneResult second = git.prepareWorkspace(
                2L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());

            assertThat(second.workspace().resolve("marker.txt")).exists();
            assertThat(Files.isDirectory(home.resolve("repos/demo.git"))).isTrue();
        }
    }

    @Test
    void fallsBackToMasterWhenMainMissing() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            fixture.exec(fixture.seed, "git", "branch", "master");
            fixture.exec(fixture.seed, "git", "push", "origin", "master");
            fixture.exec(fixture.seed, "git", "checkout", "master");
            fixture.exec(fixture.seed, "git", "branch", "-D", "main");
            fixture.exec(fixture.seed, "git", "push", "origin", "--delete", "main");

            Path home = Files.createTempDirectory("cicd-home-");
            CloneResult result = service(home).prepareWorkspace(
                1L, "demo", fixture.remote.toString(), null, null, GitAuth.none());

            assertThat(result.pomVersion()).isEqualTo("1.0.0");

            // 显式填了不存在的分支时必须失败，不能静默回落默认分支
            assertThatThrownBy(() -> service(home).prepareWorkspace(
                2L, "demo", fixture.remote.toString(), "main", null, GitAuth.none()))
                .isInstanceOf(GitException.class);
        }
    }

    @Test
    void cleansPreviousWorkspaceForSameBuildNumber() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            Path home = Files.createTempDirectory("cicd-home-");
            GitService git = service(home);

            CloneResult first = git.prepareWorkspace(
                1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());
            Files.writeString(first.workspace().resolve("stale.txt"), "stale");

            git.prepareWorkspace(1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());

            assertThat(first.workspace().resolve("stale.txt")).doesNotExist();
        }
    }
}
