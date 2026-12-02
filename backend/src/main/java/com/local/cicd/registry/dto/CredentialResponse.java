package com.local.cicd.registry.dto;

import com.local.cicd.registry.Credential;
import com.local.cicd.registry.CredentialType;

public record CredentialResponse(Long id, String name, CredentialType type,
                                 String username, boolean hasSecret) {

    public static CredentialResponse from(Credential c) {
        return new CredentialResponse(c.getId(), c.getName(), c.getType(), c.getUsername(),
            c.getSecretEnc() != null && !c.getSecretEnc().isBlank());
    }
}
