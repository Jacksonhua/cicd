package com.local.cicd.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.common.SecretCipher;
import com.local.cicd.support.AbstractIntegrationTest;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

class CredentialRegistryIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    SecretCipher cipher;

    @Test
    void storesCredentialSecretEncryptedAndNeverReturnsIt() throws Exception {
        mvc.perform(post("/api/credentials").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"deploy-key","type":"SSH_KEY","username":"git","secret":"PRIVATE-KEY-DATA"}
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.hasSecret").value(true))
            .andExpect(jsonPath("$.secret").doesNotExist());

        String raw = jdbc.queryForObject(
            "select secret_enc from git_credential where name = ?", String.class, "deploy-key");
        assertThat(raw).startsWith("v1:").doesNotContain("PRIVATE-KEY-DATA");
    }

    @Test
    void storesRegistryPasswordEncrypted() throws Exception {
        mvc.perform(post("/api/registries").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"aliyun","host":"registry.cn-hangzhou.aliyuncs.com",
                     "namespace":"team","username":"robot","password":"REG-PASS"}
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.hasPassword").value(true));

        String raw = jdbc.queryForObject(
            "select password_enc from registry where name = ?", String.class, "aliyun");
        assertThat(raw).startsWith("v1:").doesNotContain("REG-PASS");
    }

    @Test
    void listsWithoutSecrets() throws Exception {
        mvc.perform(post("/api/registries").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"local","host":"registry.local","username":"u","password":"p"}
                    """)).andExpect(status().isCreated());

        mvc.perform(get("/api/registries"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].password").doesNotExist())
            .andExpect(jsonPath("$[0].hasPassword").value(true));
    }

    @Test
    void rejectsUnknownCredentialType() throws Exception {
        mvc.perform(post("/api/credentials").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"bad","type":"NOPE","secret":"x"}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("MALFORMED_JSON"));
    }

    @Test
    void storesLargeSshKey() throws Exception {
        // 2240 字符明文，加密 + base64 后约 3k，模拟 RSA-2048 的 PKCS#8 PEM 体量
        String secret = "MIIEvQIBADANBgkqhkiG9w0BAQEFAASC".repeat(70);
        assertThat(secret).hasSizeGreaterThan(2000);

        mvc.perform(post("/api/credentials").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"rsa-key","type":"SSH_KEY","username":"git","secret":"%s"}
                    """.formatted(secret)))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.hasSecret").value(true));

        String raw = jdbc.queryForObject(
            "select secret_enc from git_credential where name = ?", String.class, "rsa-key");
        assertThat(raw).startsWith("v1:").doesNotContain(secret);
        assertThat(cipher.decrypt(raw)).isEqualTo(secret).hasSize(secret.length());
    }

    @Test
    void rejectsMaskedPlaceholderSecret() throws Exception {
        mvc.perform(post("/api/credentials").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"placeholder","type":"SSH_KEY","secret":"********"}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("SECRET_PLACEHOLDER_REJECTED"));

        assertThat(jdbc.queryForObject("select count(*) from git_credential", Integer.class))
            .isZero();
    }

    @Test
    void duplicateCredentialNameIs409() throws Exception {
        mvc.perform(post("/api/credentials").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"dup-key","type":"SSH_KEY","secret":"first"}
                    """)).andExpect(status().isCreated());

        mvc.perform(post("/api/credentials").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"dup-key","type":"HTTPS_TOKEN","secret":"second"}
                    """))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("CREDENTIAL_NAME_TAKEN"));
    }

    @Test
    void deletesRegistryInUseIs409() throws Exception {
        String body = mvc.perform(post("/api/registries").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"in-use","host":"registry.local","username":"u","password":"p"}
                    """))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        long registryId = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));

        LocalDateTime now = LocalDateTime.now();
        jdbc.update("insert into project (name, slug, repo_url, registry_id, created_at, updated_at) "
                + "values (?, ?, ?, ?, ?, ?)",
            "Ref Project", "ref-project", "https://example.com/ref.git", registryId, now, now);

        mvc.perform(delete("/api/registries/" + registryId))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("REGISTRY_IN_USE"));

        assertThat(jdbc.queryForObject("select count(*) from registry", Integer.class)).isOne();
    }

    @Test
    void normalizesRegistryHostOnWrite() throws Exception {
        mvc.perform(post("/api/registries").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"dirty-host","host":"HTTPS://Registry.Example.com//",
                     "username":"u","password":"p"}
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.host").value("registry.example.com"));

        assertThat(jdbc.queryForObject(
            "select host from registry where name = ?", String.class, "dirty-host"))
            .isEqualTo("registry.example.com");
    }
}
