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

class GitTagTest {

    private static final String KEY = "Y2ljZC10ZXN0LWtleS0wMTIzNDU2Nzg5YWJjZGVmZ2g=";

    private GitService service(Path home) {
        return new GitService(new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, null)),
            new PomVersionReader(), new CicdProperties(home.toString(), KEY));
    }

    @Test
    void createsAnnotatedTagAndPushesToRemote() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            GitService git = service(Files.createTempDirectory("cicd-home-"));
            CloneResult clone = git.prepareWorkspace(
                1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());

            git.createAnnotatedTag(clone.workspace(), "v1.0.0-261201-01", "build #1");

            assertThat(git.listTags(clone.workspace())).contains("v1.0.0-261201-01");
            assertThat(git.pushTag(clone.workspace(), "v1.0.0-261201-01", GitAuth.none()))
                .isEqualTo(PushStatus.PUSHED);

            String remoteTags = new String(new ProcessBuilder(
                "git", "--git-dir", fixture.remote.toString(), "tag", "-l")
                .start().getInputStream().readAllBytes());
            assertThat(remoteTags).contains("v1.0.0-261201-01");
        }
    }

    @Test
    void failsWhenTagAlreadyExists() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            GitService git = service(Files.createTempDirectory("cicd-home-"));
            CloneResult clone = git.prepareWorkspace(
                1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());

            git.createAnnotatedTag(clone.workspace(), "v1.0.0-261201-01", "first");

            assertThatThrownBy(() -> git.createAnnotatedTag(
                clone.workspace(), "v1.0.0-261201-01", "second"))
                .isInstanceOf(GitException.class);
        }
    }

    @Test
    void reportsFailedPushWithoutThrowing() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            GitService git = service(Files.createTempDirectory("cicd-home-"));
            CloneResult clone = git.prepareWorkspace(
                1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());
            git.createAnnotatedTag(clone.workspace(), "v9.9.9-261201-01", "local-only");

            GitService brokenRemote = service(Files.createTempDirectory("cicd-home-"));
            CloneResult other = brokenRemote.prepareWorkspace(
                1L, "demo2", fixture.remote.toString(), "main", null, GitAuth.none());
            brokenRemote.createAnnotatedTag(other.workspace(), "v9.9.9-261201-01", "x");
            new ProcessBuilder("git", "-C", other.workspace().toString(),
                "remote", "set-url", "origin", fixture.root.resolve("missing.git").toString())
                .start().waitFor();

            assertThat(brokenRemote.pushTag(other.workspace(), "v9.9.9-261201-01", GitAuth.none()))
                .isEqualTo(PushStatus.FAILED);
        }
    }
}
