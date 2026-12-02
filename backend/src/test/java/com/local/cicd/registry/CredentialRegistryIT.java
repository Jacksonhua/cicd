package com.local.cicd.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.support.AbstractIntegrationTest;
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
}
