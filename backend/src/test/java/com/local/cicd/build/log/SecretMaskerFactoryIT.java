package com.local.cicd.build.log;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.registry.CredentialService;
import com.local.cicd.registry.CredentialType;
import com.local.cicd.registry.RegistryService;
import com.local.cicd.registry.dto.CredentialRequest;
import com.local.cicd.registry.dto.RegistryRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.variable.VariableService;
import com.local.cicd.variable.dto.VariableRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class SecretMaskerFactoryIT extends AbstractIntegrationTest {

    @Autowired
    SecretMaskerFactory factory;

    @Autowired
    ProjectService projectService;

    @Autowired
    VariableService variableService;

    @Autowired
    CredentialService credentialService;

    @Autowired
    RegistryService registryService;

    @Test
    void collectsVariablesRegistryPasswordAndGitSecret() {
        var credential = credentialService.create(new CredentialRequest(
            "deploy-key", CredentialType.HTTPS_TOKEN, "git", "ghp-token-value-123"));
        var registry = registryService.create(new RegistryRequest(
            "reg", "registry.example.com", "team", "robot", "reg-password-value"));

        var project = projectService.create(new ProjectRequest(
            "Mask Demo", "https://example.com/mask.git", credential.getId(), "main",
            null, null, null, false, registry.getId(), null,
            null, null, null, null, null, null, false, null));

        variableService.upsert(project.getId(),
            new VariableRequest("db.password", "var-secret-value", true, null));
        variableService.upsert(project.getId(),
            new VariableRequest("app.port", "8081", false, null));

        SecretMasker masker = factory.forProject(projectService.get(project.getId()));

        assertThat(masker.mask("pwd=var-secret-value token=ghp-token-value-123 "
            + "reg=reg-password-value port=8081"))
            .isEqualTo("pwd=******** token=******** reg=******** port=8081");
    }
}
