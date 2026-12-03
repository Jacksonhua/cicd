package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandRunner;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.exec.OutputSink;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.registry.CredentialType;
import com.local.cicd.support.TestProperties;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** SSH 只把临时 key 路径交给联网命令；本地命令与 HTTPS 路径一个字节都不变。 */
class GitServiceSshAuthTest {

    private static final String SECRET = """
        -----BEGIN OPENSSH PRIVATE KEY-----
        U0VDUkVULU1BVEVSSUFM
        -----END OPENSSH PRIVATE KEY-----
        """;

    private static final Pattern KEY_IN_COMMAND = Pattern.compile("-i '([^']+)'");

    @Test
    void sshKeyIsPassedToNetworkCommandsAsTemporaryFile() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");
        Path workspace = Files.createTempDirectory("cicd-ws-");
        RecordingRunner runner = new RecordingRunner(false);
        GitService git = service(home, runner);

        TagOutcome outcome = git.pushTagWithDetails(workspace, "v1.0.0-261201-01",
            new GitAuth(CredentialType.SSH_KEY, "git", SECRET));

        assertThat(outcome.status()).isEqualTo(PushStatus.PUSHED);
        assertThat(runner.specs).hasSize(1);
        CommandSpec spec = runner.specs.get(0);
        String sshCommand = sshCommandArgument(spec);

        assertThat(sshCommand).startsWith("core.sshCommand=ssh -i '");
        assertThat(sshCommand).contains("-o IdentitiesOnly=yes");
        assertThat(sshCommand).contains("-o StrictHostKeyChecking=accept-new");
        assertThat(sshCommand).contains("UserKnownHostsFile='"
            + home.resolve("ssh/known_hosts") + "'");

        // 执行期间临时文件存在且内容就是私钥；命令结束后立即删除
        assertThat(runner.keyPaths).hasSize(1);
        assertThat(runner.keyPaths.get(0).startsWith(home.resolve("tmp/ssh"))).isTrue();
        assertThat(runner.keyContents).containsExactly(SECRET);
        assertThat(runner.keyPaths.get(0)).doesNotExist();

        // 私钥内容只能存在于文件里：argv 与异常描述都不得出现
        assertThat(String.join(" ", spec.argv())).doesNotContain("U0VDUkVULU1BVEVSSUFM");
        assertThat(spec.describe()).doesNotContain("U0VDUkVULU1BVEVSSUFM");
    }

    @Test
    void httpsTokenStillUsesOnlyExtraHeader() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");
        Path workspace = Files.createTempDirectory("cicd-ws-");
        RecordingRunner runner = new RecordingRunner(false);
        GitService git = service(home, runner);

        git.pushTagWithDetails(workspace, "v1", new GitAuth(CredentialType.HTTPS_TOKEN, "u", "t"));

        List<String> argv = runner.specs.get(0).argv();
        assertThat(argv).anyMatch(arg -> arg.startsWith("http.extraHeader=Authorization: Basic "));
        assertThat(argv).noneMatch(arg -> arg.contains("core.sshCommand"));
        assertThat(argv).noneMatch(arg -> arg.contains("known_hosts"));
        assertThat(home.resolve("tmp")).doesNotExist();
    }

    @Test
    void localCommandsNeverCarryCredentials() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");
        Path workspace = Files.createTempDirectory("cicd-ws-");
        Files.createDirectories(home.resolve("repos/demo.git"));
        // rev-parse 失败 → 镜像里没有 tag，先本地建 tag 再 push（本地/联网同一次调用里对照）
        RecordingRunner runner = new RecordingRunner(true);
        GitService git = service(home, runner);

        git.repushTag("demo", "git@example.com:org/repo.git", "v1.0.0-261201-02",
            "abc1234", "build #1", new GitAuth(CredentialType.SSH_KEY, "git", SECRET));

        assertThat(runner.specs).hasSize(3);
        CommandSpec tagExists = runner.specs.get(0);
        CommandSpec createTag = runner.specs.get(1);
        CommandSpec push = runner.specs.get(2);

        assertThat(tagExists.argv()).contains("rev-parse").noneMatch(GitServiceSshAuthTest::hasCredentials);
        assertThat(createTag.argv()).contains("tag").noneMatch(GitServiceSshAuthTest::hasCredentials);
        assertThat(push.argv()).contains("push");
        assertThat(sshCommandArgument(push)).contains("core.sshCommand=ssh -i");
        assertThat(runner.keyPaths).hasSize(1);
        assertThat(runner.keyPaths.get(0)).doesNotExist();
    }

    @Test
    void listTagsAndAnnotatedTagAreAlwaysLocal() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");
        Path workspace = Files.createTempDirectory("cicd-ws-");
        RecordingRunner runner = new RecordingRunner(false);
        GitService git = service(home, runner);

        git.listTags(workspace);
        git.createAnnotatedTag(workspace, "v1", "build #1");

        assertThat(runner.specs).hasSize(2);
        assertThat(runner.specs)
            .allSatisfy(spec -> assertThat(spec.argv()).noneMatch(GitServiceSshAuthTest::hasCredentials));
    }

    @Test
    void passphraseProtectedKeyFailsTagPushAsWarning() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");
        Path workspace = Files.createTempDirectory("cicd-ws-");
        RecordingRunner runner = new RecordingRunner(false);
        GitService git = service(home, runner);

        TagOutcome outcome = git.pushTagWithDetails(workspace, "v1",
            new GitAuth(CredentialType.SSH_KEY, "git", openSshKey("aes256-ctr")));

        // tag 推送失败只能降级为 WARNING，绝不能把凭据异常抛给调用方
        assertThat(outcome.status()).isEqualTo(PushStatus.FAILED);
        assertThat(outcome.message()).contains("私钥带口令").contains("ssh-agent");
        assertThat(runner.specs).isEmpty();
        assertThat(home.resolve("tmp")).doesNotExist();
    }

    @Test
    void sshKeyPathWithSpacesIsQuotedInArgv() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-").resolve("cicd home");
        Path workspace = Files.createTempDirectory("cicd-ws-");
        RecordingRunner runner = new RecordingRunner(false);
        GitService git = service(home, runner);

        git.pushTagWithDetails(workspace, "v1",
            new GitAuth(CredentialType.SSH_KEY, "git", SECRET));

        String sshCommand = sshCommandArgument(runner.specs.get(0));
        Path keyPath = runner.keyPaths.get(0);
        assertThat(keyPath.toString()).contains("cicd home");
        assertThat(sshCommand).contains("-i '" + keyPath + "'");
        assertThat(sshCommand).contains("UserKnownHostsFile='" + home.resolve("ssh/known_hosts") + "'");
        assertThat(sshCommand).doesNotContain("-i \"");
    }

    @Test
    void shellQuoteEscapesApostrophes() {
        String command = GitService.sshCommand(
            Path.of("keys", "it's.key"), Path.of("known hosts", "known_hosts"));

        assertThat(command).contains("-i '");
        assertThat(command).contains("it'\\''s.key");
        assertThat(command).contains("UserKnownHostsFile='known hosts");
    }

    private static boolean hasCredentials(String arg) {
        return arg.contains("core.sshCommand") || arg.contains("http.extraHeader");
    }

    private static String sshCommandArgument(CommandSpec spec) {
        return spec.argv().stream()
            .filter(arg -> arg.startsWith("core.sshCommand="))
            .findFirst()
            .orElseThrow(() -> new AssertionError("命令没有 core.sshCommand: " + spec.describe()));
    }

    private static GitService service(Path home, CommandRunner runner) {
        return new GitService(runner,
            new CommandResolver(new ToolProperties(null, null, null)),
            new PomVersionReader(), TestProperties.at(home));
    }

    /** 手工构造 OpenSSH 私钥载荷（magic + ciphername），用于不带 ENCRYPTED 字样的加密 key。 */
    private static String openSshKey(String cipherName) {
        byte[] magic = "openssh-key-v1\0".getBytes(StandardCharsets.US_ASCII);
        byte[] name = cipherName.getBytes(StandardCharsets.US_ASCII);
        ByteBuffer payload = ByteBuffer.allocate(magic.length + 4 + name.length);
        payload.put(magic).putInt(name.length).put(name);
        String base64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
            .encodeToString(payload.array());
        return "-----BEGIN OPENSSH PRIVATE KEY-----\n" + base64
            + "\n-----END OPENSSH PRIVATE KEY-----\n";
    }

    private static final class RecordingRunner implements CommandRunner {

        private final boolean failRevParse;
        private final List<CommandSpec> specs = new ArrayList<>();
        private final List<Path> keyPaths = new ArrayList<>();
        private final List<String> keyContents = new ArrayList<>();

        private RecordingRunner(boolean failRevParse) {
            this.failRevParse = failRevParse;
        }

        @Override
        public CommandResult run(CommandSpec spec, OutputSink sink) {
            specs.add(spec);
            recordKeyFile(spec);
            if (failRevParse && spec.argv().contains("rev-parse")) {
                return new CommandResult(1, false, Duration.ZERO, "");
            }
            return new CommandResult(0, false, Duration.ZERO, "");
        }

        @Override
        public CommandResult run(String runKey, CommandSpec spec, OutputSink sink) {
            return run(spec, sink);
        }

        @Override
        public void cancel(String runKey) {
            // 该用例不执行真实进程
        }

        private void recordKeyFile(CommandSpec spec) {
            for (String arg : spec.argv()) {
                Matcher matcher = KEY_IN_COMMAND.matcher(arg);
                if (!arg.startsWith("core.sshCommand=") || !matcher.find()) {
                    continue;
                }
                Path keyPath = Path.of(matcher.group(1));
                keyPaths.add(keyPath);
                try {
                    keyContents.add(Files.readString(keyPath, StandardCharsets.UTF_8));
                } catch (IOException e) {
                    keyContents.add("<missing>");
                }
            }
        }
    }
}
