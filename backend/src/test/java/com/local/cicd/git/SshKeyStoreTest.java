package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.registry.CredentialType;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class SshKeyStoreTest {

    private static final String SECRET = """
        -----BEGIN OPENSSH PRIVATE KEY-----
        c2VjcmV0LW1hdGVyaWFs
        -----END OPENSSH PRIVATE KEY-----
        """;

    @Test
    void writesSecretWithOwnerOnlyPermissionsAndDeletesAfterUse() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");
        SshKeyStore store = new SshKeyStore(home);
        AtomicReference<Path> keyRef = new AtomicReference<>();
        AtomicReference<String> contentRef = new AtomicReference<>();

        store.withKey(auth(SECRET), key -> {
            assertThat(key.present()).isTrue();
            assertThat(key.privateKey()).isRegularFile();
            assertThat(key.privateKey().startsWith(home.resolve("tmp/ssh"))).isTrue();
            assertThat(key.knownHosts()).isEqualTo(home.resolve("ssh/known_hosts"));
            assertThat(key.knownHosts().getParent()).isDirectory();

            keyRef.set(key.privateKey());
            try {
                contentRef.set(Files.readString(key.privateKey(), StandardCharsets.UTF_8));
                if (supportsPosix(key.privateKey())) {
                    // 目录 700、文件 600：文件创建时就是这个权限，不存在 644 窗口
                    assertThat(PosixFilePermissions.toString(
                        Files.getPosixFilePermissions(key.privateKey().getParent())))
                        .isEqualTo("rwx------");
                    assertThat(PosixFilePermissions.toString(
                        Files.getPosixFilePermissions(key.privateKey()))).isEqualTo("rw-------");
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return null;
        });

        assertThat(contentRef.get()).isEqualTo(SECRET);
        assertThat(keyRef.get()).doesNotExist();
    }

    @Test
    void deletesKeyWhenCallbackThrows() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");
        SshKeyStore store = new SshKeyStore(home);
        AtomicReference<Path> keyRef = new AtomicReference<>();

        assertThatThrownBy(() -> store.withKey(auth(SECRET), key -> {
            keyRef.set(key.privateKey());
            throw new IllegalStateException("命令失败");
        }))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("命令失败");

        assertThat(keyRef.get()).doesNotExist();
    }

    @Test
    void removesCrashLeftoversButKeepsFreshKeys() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");
        Path dir = home.resolve("tmp/ssh");
        Files.createDirectories(dir);
        Path stale = Files.writeString(dir.resolve("stale.key"), "old");
        Path fresh = Files.writeString(dir.resolve("active.key"), "new");
        Files.setLastModifiedTime(stale,
            FileTime.from(Instant.now().minus(Duration.ofHours(3))));

        new SshKeyStore(home).withKey(auth(SECRET), key -> null);

        assertThat(stale).doesNotExist();
        assertThat(fresh).exists();
    }

    @Test
    void httpsTokenNeverTouchesDisk() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");
        SshKeyStore store = new SshKeyStore(home);

        store.withKey(new GitAuth(CredentialType.HTTPS_TOKEN, "u", "token"), key -> {
            assertThat(key.present()).isFalse();
            assertThat(key.privateKey()).isNull();
            return null;
        });

        assertThat(home.resolve("tmp")).doesNotExist();
    }

    @Test
    void rejectsLegacyPemPassphraseKeyBeforeWritingIt() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");
        SshKeyStore store = new SshKeyStore(home);
        String encrypted = """
            -----BEGIN RSA PRIVATE KEY-----
            Proc-Type: 4,ENCRYPTED
            DEK-Info: AES-128-CBC,0123456789ABCDEF
            -----END RSA PRIVATE KEY-----
            """;

        assertThatThrownBy(() -> store.withKey(auth(encrypted), key -> {
            throw new AssertionError("不应执行回调");
        }))
            .isInstanceOf(GitException.class)
            .hasMessageContaining("私钥带口令")
            .hasMessageContaining("ssh-agent");

        assertThat(home.resolve("tmp")).doesNotExist();
    }

    @Test
    void rejectsPassphraseProtectedOpenSshKeyBeforeWritingIt() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");
        SshKeyStore store = new SshKeyStore(home);
        String encrypted = openSshKey("aes256-ctr");

        // OpenSSH 新格式没有 ENCRYPTED 字样，只能解码载荷读 ciphername
        assertThat(encrypted).doesNotContain("ENCRYPTED");
        assertThatThrownBy(() -> store.withKey(auth(encrypted), key -> {
            throw new AssertionError("不应执行回调");
        }))
            .isInstanceOf(GitException.class)
            .hasMessageContaining("私钥带口令")
            .hasMessageContaining("ssh-agent");

        assertThat(home.resolve("tmp")).doesNotExist();
    }

    @Test
    void acceptsUnencryptedOpenSshKey() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");

        new SshKeyStore(home).withKey(auth(openSshKey("none")), key -> {
            assertThat(key.present()).isTrue();
            return null;
        });
    }

    private static GitAuth auth(String secret) {
        return new GitAuth(CredentialType.SSH_KEY, "git", secret);
    }

    private static boolean supportsPosix(Path path) {
        return path.getFileSystem().supportedFileAttributeViews().contains("posix");
    }

    /** 手工构造 OpenSSH 私钥：magic + ssh string(ciphername)，足以驱动 ciphername 检查。 */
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
}
