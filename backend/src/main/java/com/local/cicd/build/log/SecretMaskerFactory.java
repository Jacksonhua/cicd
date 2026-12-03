package com.local.cicd.build.log;

import com.local.cicd.common.SecretCipher;
import com.local.cicd.project.Project;
import com.local.cicd.registry.CredentialRepository;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.variable.ProjectVariableRepository;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class SecretMaskerFactory {

    private final ProjectVariableRepository variables;
    private final CredentialRepository credentials;
    private final RegistryRepository registries;
    private final SecretCipher cipher;

    public SecretMaskerFactory(ProjectVariableRepository variables,
                               CredentialRepository credentials,
                               RegistryRepository registries,
                               SecretCipher cipher) {
        this.variables = variables;
        this.credentials = credentials;
        this.registries = registries;
        this.cipher = cipher;
    }

    public SecretMasker forProject(Project project) {
        List<String> values = new ArrayList<>();
        variables.findByProjectIdOrderByKeyAsc(project.getId()).stream()
            .filter(variable -> Boolean.TRUE.equals(variable.getIsSecret()))
            .map(variable -> cipher.decrypt(variable.getValueEnc()))
            .forEach(values::add);
        if (project.getGitCredentialId() != null) {
            credentials.findById(project.getGitCredentialId())
                .ifPresent(credential -> values.add(cipher.decrypt(credential.getSecretEnc())));
        }
        if (project.getRegistryId() != null) {
            registries.findById(project.getRegistryId())
                .ifPresent(registry -> values.add(cipher.decrypt(registry.getPasswordEnc())));
        }
        return SecretMasker.of(values);
    }
}
