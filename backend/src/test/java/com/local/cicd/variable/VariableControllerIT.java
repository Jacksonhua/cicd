package com.local.cicd.variable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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

class VariableControllerIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private long createProject(String name) throws Exception {
        String body = mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"%s","repoUrl":"https://example.com/%s.git"}
                    """.formatted(name, name)))
            .andReturn().getResponse().getContentAsString();
        return Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));
    }

    private void upsert(long projectId, String key, String value, boolean secret) throws Exception {
        mvc.perform(post("/api/projects/" + projectId + "/variables")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"key":"%s","value":"%s","isSecret":%s}
                    """.formatted(key, value, secret)))
            .andExpect(status().isOk());
    }

    @Test
    void storesValueEncrypted() throws Exception {
        long id = createProject("Var Store");
        upsert(id, "db.password", "super-secret", true);

        String raw = jdbc.queryForObject(
            "select value_enc from project_variable where var_key = ?", String.class, "db.password");
        assertThat(raw).startsWith("v1:").doesNotContain("super-secret");
    }

    @Test
    void hidesSecretValueInResponse() throws Exception {
        long id = createProject("Var Hide");
        upsert(id, "db.password", "super-secret", true);

        mvc.perform(get("/api/projects/" + id + "/variables"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].key").value("db.password"))
            .andExpect(jsonPath("$[0].value").doesNotExist())
            .andExpect(jsonPath("$[0].hasValue").value(true));
    }

    @Test
    void returnsPlainValueForNonSecret() throws Exception {
        long id = createProject("Var Plain");
        upsert(id, "app.port", "8081", false);

        mvc.perform(get("/api/projects/" + id + "/variables"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].value").value("8081"));
    }

    @Test
    void upsertOverwritesExistingKey() throws Exception {
        long id = createProject("Var Overwrite");
        upsert(id, "app.port", "8081", false);
        upsert(id, "app.port", "9090", false);

        mvc.perform(get("/api/projects/" + id + "/variables"))
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].value").value("9090"));
    }

    @Test
    void deletesByKey() throws Exception {
        long id = createProject("Var Delete");
        upsert(id, "app.port", "8081", false);

        mvc.perform(delete("/api/projects/" + id + "/variables/app.port"))
            .andExpect(status().isNoContent());

        mvc.perform(get("/api/projects/" + id + "/variables"))
            .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void upsertResponseDoesNotLeakSecret() throws Exception {
        long id = createProject("Var Echo");

        mvc.perform(post("/api/projects/" + id + "/variables")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"key":"db.password","value":"super-secret","isSecret":true}
                    """))
            .andExpect(status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                .content().string(org.hamcrest.Matchers.not(
                    org.hamcrest.Matchers.containsString("super-secret"))));
    }

    @Test
    void returns404ForMissingProject() throws Exception {
        mvc.perform(get("/api/projects/999/variables"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("PROJECT_NOT_FOUND"));
    }

    @Test
    void rejectsMaskedPlaceholderAsSecretValue() throws Exception {
        long id = createProject("Var Placeholder");

        mvc.perform(post("/api/projects/" + id + "/variables")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"key":"db.password","value":"********","isSecret":true}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("SECRET_PLACEHOLDER_REJECTED"));
    }

    @Test
    void rejectsMaskedPlaceholderForNonSecretValue() throws Exception {
        long id = createProject("Var Plain Placeholder");

        mvc.perform(post("/api/projects/" + id + "/variables")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"key":"app.name","value":"********","isSecret":false}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("SECRET_PLACEHOLDER_REJECTED"));
    }

    @Test
    void rejectsBlankSecretValue() throws Exception {
        long id = createProject("Var Blank Secret");

        mvc.perform(post("/api/projects/" + id + "/variables")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"key":"db.password","value":"","isSecret":true}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("SECRET_PLACEHOLDER_REJECTED"))
            .andExpect(jsonPath("$.message").value("敏感值不能为空"));
    }

    @Test
    void rejectsInvalidKey() throws Exception {
        long id = createProject("Var BadKey");

        mvc.perform(post("/api/projects/" + id + "/variables")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"key":"Bad Key!","value":"x","isSecret":false}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_VARIABLE_KEY"));
    }
}
