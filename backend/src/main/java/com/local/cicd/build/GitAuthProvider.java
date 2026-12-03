package com.local.cicd.build;

import com.local.cicd.common.SecretCipher;
import com.local.cicd.git.GitAuth;
import com.local.cicd.project.Project;
import com.local.cicd.registry.CredentialRepository;
import org.springframework.stereotype.Component;

@Component
public class GitAuthProvider {

    private final CredentialRepository credentials;
    private final SecretCipher cipher;

    public GitAuthProvider(CredentialRepository credentials, SecretCipher cipher) {
        this.credentials = credentials;
        this.cipher = cipher;
    }

    public GitAuth forProject(Project project) {
        if (project.getGitCredentialId() == null) {
            return GitAuth.none();
        }
        return credentials.findById(project.getGitCredentialId())
            .map(credential -> new GitAuth(credential.getType(), credential.getUsername(),
                cipher.decrypt(credential.getSecretEnc())))
            .orElse(GitAuth.none());
    }
}
