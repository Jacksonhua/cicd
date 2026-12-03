package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.registry.CredentialType;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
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
                if (key.privateKey().getFileSystem()
                    .supportedFileAttributeViews().contains("posix")) {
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
    void rejectsPassphraseProtectedKeyBeforeWritingIt() throws Exception {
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
            .hasMessageContaining("暂不支持带口令的私钥")
            .hasMessageContaining("ssh-agent");

        assertThat(home.resolve("tmp")).doesNotExist();
    }

    private static GitAuth auth(String secret) {
        return new GitAuth(CredentialType.SSH_KEY, "git", secret);
    }
}
