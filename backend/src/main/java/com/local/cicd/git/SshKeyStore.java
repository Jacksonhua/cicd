package com.local.cicd.git;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.registry.CredentialType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * SSH 私钥的临时落盘与清理。
 *
 * <p>私钥只写到 {@code {CICD_HOME}/tmp/ssh/{uuid}.key}，绝不进入 argv、日志或异常；
 * POSIX 下权限 600，Windows 无法表达 POSIX 权限，跳过。{@link #withKey} 保证回调无论
 * 成功还是抛异常都会删除临时文件。
 *
 * <p>host key 采用 TOFU：固定使用 {@code {CICD_HOME}/ssh/known_hosts}，首次连接记录，
 * 之后校验，避免首次构建因 StrictHostKeyChecking=yes 直接失败。
 */
public class SshKeyStore {

    private static final Logger log = LoggerFactory.getLogger(SshKeyStore.class);
    private static final Set<PosixFilePermission> OWNER_ONLY =
        PosixFilePermissions.fromString("rw-------");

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
        if (auth.secret().contains("ENCRYPTED")) {
            // 无 agent 时加密私钥会卡在 stdin 等口令，直接拒绝而不是让构建挂十分钟
            throw new GitException("暂不支持带口令的私钥，请使用 ssh-agent 或去掉口令");
        }

        Path dir = home.resolve("tmp").resolve("ssh");
        Path keyFile = dir.resolve(UUID.randomUUID() + ".key");
        try {
            Files.createDirectories(dir);
            Files.createDirectories(knownHosts().getParent());
            Files.writeString(keyFile, auth.secret(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            restrictToOwner(keyFile);
        } catch (IOException | RuntimeException e) {
            deleteQuietly(keyFile);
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

    private static void restrictToOwner(Path file) throws IOException {
        if (!file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            return; // Windows：没有 POSIX 权限语义，文件继承目录 ACL
        }
        Files.setPosixFilePermissions(file, OWNER_ONLY);
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("删除临时 SSH 私钥失败: {}", file);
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
                deleteQuietly(privateKey);
            }
        }
    }
}
