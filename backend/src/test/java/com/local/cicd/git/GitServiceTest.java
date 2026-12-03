package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandRunner;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.exec.OutputSink;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.registry.CredentialType;
import com.local.cicd.support.GitFixture;
import com.local.cicd.support.TestProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class GitServiceTest {

    private GitService service(Path home) {
        return new GitService(
            new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, null)),
            new PomVersionReader(),
            TestProperties.at(home));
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
    void readsPomFromModuleSubdirectory() throws Exception {
        try (GitFixture fixture = GitFixture.create("2.3.4")) {
            Path backend = Files.createDirectories(fixture.seed.resolve("backend"));
            Files.move(fixture.seed.resolve("pom.xml"), backend.resolve("pom.xml"));
            fixture.exec(fixture.seed, "git", "add", "-A");
            fixture.exec(fixture.seed, "git", "-c", "user.name=f", "-c", "user.email=f@l",
                "commit", "-m", "move pom into backend");
            fixture.exec(fixture.seed, "git", "push");

            CloneResult result = service(Files.createTempDirectory("cicd-home-"))
                .prepareWorkspace(1L, "demo", fixture.remote.toString(), "main", "backend",
                    GitAuth.none());

            // 模块路径是仓库内相对路径：版本号从 backend/pom.xml 读，不是根 pom.xml
            assertThat(result.pomVersion()).isEqualTo("2.3.4");
            assertThat(result.workspace().resolve("backend/pom.xml")).exists();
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

    @Test
    void checksOutExplicitCommitSha() throws Exception {
        try (GitFixture fixture = GitFixture.create("2.0.0")) {
            Path home = Files.createTempDirectory("cicd-home-");
            String first = fixture.headSha();
            fixture.commitFile("marker.txt", "second");

            CloneResult result = service(home).prepareWorkspace(
                1L, "demo", fixture.remote.toString(), first, null, GitAuth.none());

            assertThat(result.commitSha()).isEqualTo(first);
            assertThat(result.pomVersion()).isEqualTo("2.0.0");
            assertThat(result.workspace().resolve("pom.xml")).exists();
            // 显式 sha 必须真的检出该提交，不能用默认分支顶替
            assertThat(result.workspace().resolve("marker.txt")).doesNotExist();
        }
    }

    @Test
    void sshKeyDoesNotUseHttpAuthorizationHeader() {
        // SSH 走 core.sshCommand 与临时 key 文件，authArgs 只负责 HTTPS 的 header
        assertThat(GitService.authArgs(
            new GitAuth(CredentialType.SSH_KEY, "git", "-----BEGIN KEY-----"))).isEmpty();
        assertThat(GitService.authArgs(null)).isEmpty();
        assertThat(GitService.authArgs(GitAuth.none())).isEmpty();
    }

    @Test
    void httpsCredentialsProduceAuthorizationHeader() {
        assertThat(GitService.authArgs(new GitAuth(CredentialType.HTTPS_TOKEN, "u", "t")))
            .isNotEmpty()
            .anyMatch(arg -> arg.startsWith("http.extraHeader=Authorization: Basic "));
    }

    @Test
    void stripsUserInfoOnlyForHttpRemoteUrls() {
        assertThat(GitService.stripUserInfo("https://u:p@host/x.git"))
            .isEqualTo("https://host/x.git");
        assertThat(GitService.stripUserInfo("http://u:p@host/x.git"))
            .isEqualTo("http://host/x.git");
        assertThat(GitService.stripUserInfo("https://host/x.git"))
            .isEqualTo("https://host/x.git");
        // SSH 的 git@ 是用户名，剥掉会导致第二次 fetch 认证失败
        assertThat(GitService.stripUserInfo("ssh://git@github.com/org/repo.git"))
            .isEqualTo("ssh://git@github.com/org/repo.git");
        assertThat(GitService.stripUserInfo("git@github.com:org/repo.git"))
            .isEqualTo("git@github.com:org/repo.git");
        assertThat(GitService.stripUserInfo("file:///srv/repo.git"))
            .isEqualTo("file:///srv/repo.git");
    }

    @Test
    void failureOutputNeverLeaksCredentials() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");
        String secret = "supersecret";
        String url = "https://u:" + secret + "@127.0.0.1:1/x.git";
        CommandRunner failing = new CommandRunner() {
            @Override
            public CommandResult run(CommandSpec spec, OutputSink sink) {
                return new CommandResult(128, false, Duration.ZERO,
                    "fatal: unable to access '" + url + "': Could not resolve host");
            }

            @Override
            public CommandResult run(String runKey, CommandSpec spec, OutputSink sink) {
                return run(spec, sink);
            }

            @Override
            public void cancel(String runKey) {
                // 该用例不涉及真实进程
            }
        };
        GitService git = new GitService(failing,
            new CommandResolver(new ToolProperties(null, null, null)),
            new PomVersionReader(), TestProperties.at(home));

        assertThatThrownBy(() -> git.prepareWorkspace(1L, "demo", url, null, null, GitAuth.none()))
            .isInstanceOf(GitException.class)
            .hasMessageNotContaining(secret)
            .hasMessageContaining("https://***@127.0.0.1:1/x.git");
    }

    @Test
    void rejectsSlugEscapingHome() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");

        assertThatThrownBy(() -> service(home).prepareWorkspace(
            1L, "..", "https://example.invalid/x.git", null, null, GitAuth.none()))
            .isInstanceOf(GitException.class)
            .hasMessageContaining("非法的项目标识");

        // 越界在创建任何目录/发起克隆之前就被拦住
        assertThat(home.resolve("workspaces")).doesNotExist();
        assertThat(home.resolve("repos")).doesNotExist();
    }
}
