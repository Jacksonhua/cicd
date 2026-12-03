package com.local.cicd.git;

import com.local.cicd.registry.CredentialType;

/**
 * git 拉取凭据。{@code SSH_KEY} 的 secret 是解密后的私钥，由 {@link SshKeyStore}
 * 写进临时文件并通过 {@code core.sshCommand} 使用；{@code HTTPS_TOKEN} 走
 * {@code http.extraHeader}。
 */
public record GitAuth(CredentialType type, String username, String secret) {

    public static GitAuth none() {
        return new GitAuth(null, null, null);
    }

    public boolean present() {
        return secret != null && !secret.isBlank();
    }
}
