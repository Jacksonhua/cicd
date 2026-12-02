package com.local.cicd.git;

import com.local.cicd.registry.CredentialType;

/**
 * git 拉取凭据。{@code SSH_KEY} 在本阶段尚未实现写临时 key 的逻辑，按无凭据处理。
 */
public record GitAuth(CredentialType type, String username, String secret) {

    public static GitAuth none() {
        return new GitAuth(null, null, null);
    }

    public boolean present() {
        return secret != null && !secret.isBlank();
    }
}
