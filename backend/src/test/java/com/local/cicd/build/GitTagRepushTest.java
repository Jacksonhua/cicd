package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.git.CloneResult;
import com.local.cicd.git.GitAuth;
import com.local.cicd.git.GitException;
import com.local.cicd.git.GitService;
import com.local.cicd.git.PomVersionReader;
import com.local.cicd.git.PushStatus;
import com.local.cicd.support.GitFixture;
import com.local.cicd.support.TestProperties;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class GitTagRepushTest {

    private GitService service(Path home) {
        return new GitService(new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, null)),
            new PomVersionReader(), TestProperties.at(home));
    }

    private static String remoteTags(Path mirror) throws Exception {
        Process process = new ProcessBuilder("git", "--git-dir", mirror.toString(), "tag", "-l")
            .redirectErrorStream(true).start();
        return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    @Test
    void createsTagInMirrorAndPushesWhenWorkspaceIsGone() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            Path home = Files.createTempDirectory("cicd-home-");
            GitService git = service(home);
            CloneResult clone = git.prepareWorkspace(
                1L, "retag", fixture.remote.toString(), "main", null, GitAuth.none());
            Path workspace = clone.workspace();

            // 模拟"工作区已被清理"：tag 只在远端出现过，镜像里还没有
            PushStatus status = git.repushTag("retag", fixture.remote.toString(),
                "v1.0.0-261201-07", clone.commitSha(), "build #1", GitAuth.none());

            assertThat(status).isEqualTo(PushStatus.PUSHED);
            assertThat(remoteTags(fixture.remote)).contains("v1.0.0-261201-07");
            assertThat(remoteTags(home.resolve("repos/retag.git"))).contains("v1.0.0-261201-07");
            assertThat(workspace).exists();
        }
    }

    @Test
    void isIdempotentWhenTagAlreadyInMirror() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            Path home = Files.createTempDirectory("cicd-home-");
            GitService git = service(home);
            CloneResult clone = git.prepareWorkspace(
                1L, "retag2", fixture.remote.toString(), "main", null, GitAuth.none());

            assertThat(git.repushTag("retag2", fixture.remote.toString(), "v1.0.0-261201-08",
                clone.commitSha(), "first", GitAuth.none())).isEqualTo(PushStatus.PUSHED);
            assertThat(git.repushTag("retag2", fixture.remote.toString(), "v1.0.0-261201-08",
                clone.commitSha(), "second", GitAuth.none())).isEqualTo(PushStatus.PUSHED);

            assertThat(remoteTags(fixture.remote)).contains("v1.0.0-261201-08");
        }
    }

    @Test
    void failsWhenMirrorIsMissing() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");

        assertThatThrownBy(() -> service(home).repushTag("nope",
            "https://example.com/nope.git", "v1.0.0-261201-09", "abc1234", "x", GitAuth.none()))
            .isInstanceOf(GitException.class)
            .hasMessageContaining("镜像");
    }
}
