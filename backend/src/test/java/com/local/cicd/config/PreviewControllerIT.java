package com.local.cicd.config;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class PreviewControllerIT extends AbstractIntegrationTest {

    private static final String ENV_CONTENT = "$.files[?(@.name=='env')].content";

    @Autowired
    MockMvc mvc;

    private long createProject(String name) throws Exception {
        String body = mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"%s","repoUrl":"https://example.com/%s.git"}
                    """.formatted(name, name)))
            .andReturn().getResponse().getContentAsString();
        return Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));
    }

    @Test
    void rendersEnvAndYmlWithSecretsMasked() throws Exception {
        long p = createProject("Preview App");

        mvc.perform(post("/api/projects/" + p + "/variables")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"key":"spring.datasource.password","value":"real-secret","isSecret":true}
                """)).andExpect(status().isOk());
        mvc.perform(post("/api/projects/" + p + "/variables")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"key":"spring.datasource.url","value":"jdbc:mysql://db/x","isSecret":false}
                """)).andExpect(status().isOk());

        mvc.perform(post("/api/projects/" + p + "/config-outputs")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"name":"env","format":"ENV","targetPath":".env","enabled":true,"sort":0}
                """)).andExpect(status().isCreated());
        mvc.perform(post("/api/projects/" + p + "/config-outputs")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"name":"yml","format":"YML","targetPath":"config/application-prod.yml",
                 "enabled":true,"sort":1}
                """)).andExpect(status().isCreated());

        String body = mvc.perform(get("/api/projects/" + p + "/preview"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.slug").value("preview-app"))
            .andExpect(jsonPath("$.settings.imageRepo").value("preview-app"))
            .andExpect(jsonPath("$.files.length()").value(2))
            // EnvRenderer 对含 `*` 的值加双引号；预览在渲染前替换成 MASK，所以这里是带引号的形态
            .andExpect(jsonPath(ENV_CONTENT,
                hasItem(containsString("SPRING_DATASOURCE_PASSWORD=\"********\""))))
            .andExpect(jsonPath(ENV_CONTENT, not(hasItem(containsString("real-secret")))))
            .andReturn().getResponse().getContentAsString();

        org.assertj.core.api.Assertions.assertThat(body).doesNotContain("real-secret");
    }

    @Test
    void skipsDisabledOutputs() throws Exception {
        long p = createProject("Preview Disabled");
        mvc.perform(post("/api/projects/" + p + "/config-outputs")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"name":"off","format":"ENV","targetPath":".env","enabled":false,"sort":0}
                """)).andExpect(status().isCreated());

        mvc.perform(get("/api/projects/" + p + "/preview"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.files.length()").value(0));
    }

    @Test
    void excludesBuildAnchorOutputs() throws Exception {
        long p = createProject("Preview Build Anchor");
        mvc.perform(post("/api/projects/" + p + "/config-outputs")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"name":"env","format":"ENV","targetPath":".env","enabled":true,"sort":0}
                """)).andExpect(status().isCreated());
        mvc.perform(post("/api/projects/" + p + "/config-outputs")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"name":"build-yml","format":"YML","anchor":"BUILD",
                 "targetPath":"src/main/resources/application-prod.yml","enabled":true,"sort":1}
                """)).andExpect(status().isCreated());

        mvc.perform(get("/api/projects/" + p + "/preview"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.files.length()").value(1))
            .andExpect(jsonPath("$.files[*].name", hasItem("env")))
            .andExpect(jsonPath("$.files[*].name", not(hasItem("build-yml"))));
    }

    @Test
    void masksSecretsInVariableList() throws Exception {
        long p = createProject("Preview Variables");
        mvc.perform(post("/api/projects/" + p + "/variables")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"key":"spring.datasource.password","value":"real-secret","isSecret":true}
                """)).andExpect(status().isOk());

        mvc.perform(get("/api/projects/" + p + "/preview"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.variables[?(@.key=='spring.datasource.password')].value",
                hasItem("********")))
            .andExpect(jsonPath("$.variables[?(@.key=='spring.datasource.password')].secret",
                hasItem(true)));
    }

    @Test
    void missingProjectIs404() throws Exception {
        mvc.perform(get("/api/projects/999/preview"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("PROJECT_NOT_FOUND"));
    }
}
