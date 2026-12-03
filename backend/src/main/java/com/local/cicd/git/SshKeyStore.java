package com.local.cicd.git;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.registry.CredentialType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * SSH 私钥的临时落盘与清理。
 *
 * <p>私钥只写到 {@code {CICD_HOME}/tmp/ssh/{uuid}.key}，绝不进入 argv、日志或异常。
 * POSIX 下文件<b>创建即 600</b>（父目录 700），不存在先写后 chmod 的可读窗口；
 * Windows 无法表达 POSIX 权限，跳过。{@link #withKey} 保证回调无论成功还是抛异常
 * 都会删除临时文件。
 *
 * <p>host key 采用 TOFU：固定使用 {@code {CICD_HOME}/ssh/known_hosts}，首次连接记录，
 * 之后校验，避免首次构建因 StrictHostKeyChecking=yes 直接失败。
 */
public class SshKeyStore {

    private static final Logger log = LoggerFactory.getLogger(SshKeyStore.class);
    private static final Set<PosixFilePermission> OWNER_ONLY_DIR =
        PosixFilePermissions.fromString("rwx------");
    private static final Set<PosixFilePermission> OWNER_ONLY_FILE =
        PosixFilePermissions.fromString("rw-------");
    /** 构建最长 30 分钟，超过 2 小时的 key 一定是崩溃遗留。 */
    private static final Duration STALE_AGE = Duration.ofHours(2);
    private static final String OPENSSH_BEGIN = "-----BEGIN OPENSSH PRIVATE KEY-----";
    private static final String OPENSSH_END = "-----END OPENSSH PRIVATE KEY-----";
    private static final byte[] OPENSSH_MAGIC =
        "openssh-key-v1\0".getBytes(StandardCharsets.US_ASCII);

    private final Path home;

    public SshKeyStore(CicdProperties properties) {
        this(Path.of(properties.home()));
    }

    public SshKeyStore(Path home) {
        this.home = home.toAbsolutePath().normalize();
    }

    /** 非 SSH 凭据不落盘，直接以 {@link SshKey#none()} 执行回调。 */
    public <T> T withKey(GitAuth auth, Function<SshKey, T> action) {
        SshKey key = materialize(auth);
        try {
            return action.apply(key);
        } finally {
            key.delete();
        }
    }

    SshKey materialize(GitAuth auth) {
        if (auth == null || !auth.present() || auth.type() != CredentialType.SSH_KEY) {
            return SshKey.none();
        }
        rejectPassphraseProtected(auth.secret());

        Path dir = home.resolve("tmp").resolve("ssh");
        Path keyFile = dir.resolve(UUID.randomUUID() + ".key");
        boolean posix = supportsPosix(home);
        try {
            createPrivateDirectory(dir, posix);
            Files.createDirectories(knownHosts().getParent());
            cleanupStaleKeys(dir);
            createPrivateFile(keyFile, posix);
            Files.write(keyFile, auth.secret().getBytes(StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            deleteQuietly(keyFile, true);
            if (e instanceof GitException gitException) {
                throw gitException;
            }
            // 只带路径，绝不带私钥内容
            throw new GitException("写入临时 SSH 私钥失败: " + keyFile, e);
        }
        return new SshKey(keyFile, knownHosts());
    }

    /** 首次调用时创建 {@code {CICD_HOME}/ssh}；known_hosts 本身由 ssh 按需写入。 */
    Path knownHosts() {
        return home.resolve("ssh").resolve("known_hosts");
    }

    private static void createPrivateDirectory(Path dir, boolean posix) throws IOException {
        if (!posix) {
            Files.createDirectories(dir);
            return;
        }
        Files.createDirectories(dir,
            PosixFilePermissions.asFileAttribute(OWNER_ONLY_DIR));
        // 历史目录可能建成了 755，这里一并收紧
        Files.setPosixFilePermissions(dir, OWNER_ONLY_DIR);
    }

    /** 文件存在的那一刻就是 600，避免默认权限创建后再 chmod 的读取窗口。 */
    private static void createPrivateFile(Path file, boolean posix) throws IOException {
        if (posix) {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(OWNER_ONLY_FILE));
        } else {
            Files.createFile(file);
        }
    }

    private void cleanupStaleKeys(Path dir) {
        Instant cutoff = Instant.now().minus(STALE_AGE);
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(SshKeyStore::isKeyFile)
                .filter(file -> isOlderThan(file, cutoff))
                .forEach(SshKeyStore::deleteStale);
        } catch (IOException e) {
            log.warn("扫描临时 SSH 私钥目录失败: {}", dir);
        }
    }

    private static boolean isKeyFile(Path file) {
        return file.getFileName().toString().endsWith(".key") && Files.isRegularFile(file);
    }

    private static boolean isOlderThan(Path file, Instant cutoff) {
        try {
            return Files.getLastModifiedTime(file).toInstant().isBefore(cutoff);
        } catch (IOException e) {
            return false;
        }
    }

    private static void deleteStale(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("删除崩溃遗留的临时 SSH 私钥失败: {}", file);
        }
    }

    /**
     * 带口令的私钥不能落盘：没有 agent 时会卡在 stdin 等口令。
     * 旧 PEM 用 {@code ENCRYPTED} 标记；OpenSSH 新格式把 ciphername 放在
     * base64 载荷里（加密时不是 {@code none}），必须解码后判断。
     */
    static void rejectPassphraseProtected(String secret) {
        if (secret.contains("ENCRYPTED")) {
            throw passphraseException();
        }
        String cipherName = openSshCipherName(secret);
        if (cipherName != null && !"none".equals(cipherName)) {
            throw passphraseException();
        }
    }

    private static GitException passphraseException() {
        return new GitException("私钥带口令，暂不支持自动解密；请使用 ssh-agent 或去掉口令");
    }

    /** 解析 OpenSSH 私钥载荷里的第一个 SSH string；格式不符返回 null（交给 ssh 自己报错）。 */
    private static String openSshCipherName(String secret) {
        int begin = secret.indexOf(OPENSSH_BEGIN);
        int end = begin < 0 ? -1 : secret.indexOf(OPENSSH_END, begin + OPENSSH_BEGIN.length());
        if (begin < 0 || end < 0) {
            return null;
        }
        byte[] blob;
        try {
            String base64 = secret.substring(begin + OPENSSH_BEGIN.length(), end)
                .replaceAll("\\s", "");
            blob = Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (blob.length < OPENSSH_MAGIC.length + 4
            || !startsWith(blob, OPENSSH_MAGIC)) {
            return null;
        }
        int offset = OPENSSH_MAGIC.length;
        int length = ((blob[offset] & 0xff) << 24)
            | ((blob[offset + 1] & 0xff) << 16)
            | ((blob[offset + 2] & 0xff) << 8)
            | (blob[offset + 3] & 0xff);
        offset += 4;
        if (length < 0 || offset + length > blob.length) {
            return null;
        }
        return new String(blob, offset, length, StandardCharsets.US_ASCII);
    }

    private static boolean startsWith(byte[] blob, byte[] prefix) {
        for (int i = 0; i < prefix.length; i++) {
            if (blob[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean supportsPosix(Path path) {
        return path.getFileSystem().supportedFileAttributeViews().contains("posix");
    }

    private static void deleteQuietly(Path file, boolean keyFile) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            if (keyFile) {
                // 私钥残留是安全问题：ERROR，但只记录路径
                log.error("删除临时 SSH 私钥失败: {}", file, e);
            } else {
                log.warn("删除临时 SSH 私钥失败: {}", file);
            }
        }
    }

    /**
     * 一次凭据作用域内的临时 key 与 known_hosts 路径。
     * {@code privateKey} 为 null 表示没有 SSH 凭据，调用方不应附加 sshCommand。
     */
    public record SshKey(Path privateKey, Path knownHosts) {

        private static final SshKey NONE = new SshKey(null, null);

        static SshKey none() {
            return NONE;
        }

        public boolean present() {
            return privateKey != null;
        }

        void delete() {
            if (privateKey != null) {
                deleteQuietly(privateKey, true);
            }
        }
    }
}
