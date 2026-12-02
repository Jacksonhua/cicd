package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.support.GitFixture;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class GitTagTest {

    private static final String KEY = "Y2ljZC10ZXN0LWtleS0wMTIzNDU2Nzg5YWJjZGVmZ2g=";
    private static final String TAG = "v1.0.0-261201-01";

    private GitService service(Path home) {
        return new GitService(new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, null)),
            new PomVersionReader(), new CicdProperties(home.toString(), KEY));
    }

    private static String git(Path workDir, String... args) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(
            Stream.concat(Stream.of("git"), Arrays.stream(args)).toList());
        builder.directory(workDir.toFile());
        builder.redirectErrorStream(true);
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(),
            StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as("git %s: %s", String.join(" ", args), output).isZero();
        return output;
    }

    @Test
    void createsAnnotatedTagAndPushesToRemote() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            GitService git = service(Files.createTempDirectory("cicd-home-"));
            CloneResult clone = git.prepareWorkspace(
                1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());

            git.createAnnotatedTag(clone.workspace(), TAG, "build #1");

            assertThat(git.listTags(clone.workspace())).contains(TAG);
            // tagger 身份必须来自 argv，而不是主机上的 ~/.gitconfig
            assertThat(git(clone.workspace(), "for-each-ref",
                "--format=%(taggername)", "refs/tags/" + TAG).trim()).isEqualTo("cicd");
            assertThat(git(clone.workspace(), "for-each-ref",
                "--format=%(taggeremail)", "refs/tags/" + TAG).trim()).contains("cicd@local");

            assertThat(git.pushTag(clone.workspace(), TAG, GitAuth.none()))
                .isEqualTo(PushStatus.PUSHED);

            String remoteTags = new String(new ProcessBuilder(
                "git", "--git-dir", fixture.remote.toString(), "tag", "-l")
                .start().getInputStream().readAllBytes());
            assertThat(remoteTags).contains(TAG);
        }
    }

    @Test
    void failsWhenTagAlreadyExists() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            GitService git = service(Files.createTempDirectory("cicd-home-"));
            CloneResult clone = git.prepareWorkspace(
                1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());

            git.createAnnotatedTag(clone.workspace(), TAG, "first");

            assertThatThrownBy(() -> git.createAnnotatedTag(clone.workspace(), TAG, "second"))
                .isInstanceOf(GitException.class);

            assertThat(git.listTags(clone.workspace()).stream()
                .filter(TAG::equals).toList()).hasSize(1);
            assertThat(git(clone.workspace(), "for-each-ref",
                "--format=%(contents:subject)", "refs/tags/" + TAG).trim())
                .isEqualTo("first");
        }
    }

    @Test
    void reportsFailedPushWithoutThrowing() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            GitService git = service(Files.createTempDirectory("cicd-home-"));
            CloneResult clone = git.prepareWorkspace(
                1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());
            git.createAnnotatedTag(clone.workspace(), "v9.9.9-261201-01", "local-only");

            // 换成带 token 的不可达 https 远端：既验证不抛异常，也验证原因里 token 被打码
            git(clone.workspace(), "remote", "set-url", "origin",
                "https://user:s3cr3t-token@127.0.0.1:1/repo.git");

            TagOutcome outcome = git.pushTagWithDetails(
                clone.workspace(), "v9.9.9-261201-01", GitAuth.none());

            assertThat(outcome.status()).isEqualTo(PushStatus.FAILED);
            assertThat(outcome.tag()).isEqualTo("v9.9.9-261201-01");
            assertThat(outcome.message()).isNotBlank();
            assertThat(outcome.message()).doesNotContain("s3cr3t-token");
            assertThat(git.pushTag(clone.workspace(), "v9.9.9-261201-01", GitAuth.none()))
                .isEqualTo(PushStatus.FAILED);
        }
    }

    @Test
    void successfulPushHasNoMessage() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            GitService git = service(Files.createTempDirectory("cicd-home-"));
            CloneResult clone = git.prepareWorkspace(
                1L, "demo", fixture.remote.toString(), "main", null, GitAuth.none());
            git.createAnnotatedTag(clone.workspace(), TAG, "build #1");

            TagOutcome outcome = git.pushTagWithDetails(clone.workspace(), TAG, GitAuth.none());

            assertThat(outcome.status()).isEqualTo(PushStatus.PUSHED);
            assertThat(outcome.message()).isNull();
        }
    }
}
