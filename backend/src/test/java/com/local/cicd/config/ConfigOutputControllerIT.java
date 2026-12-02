package com.local.cicd.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class ConfigOutputControllerIT extends AbstractIntegrationTest {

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
    void createsEnvOutputWithDeployAnchorByDefault() throws Exception {
        long p = createProject("Cfg Env");

        mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"app-env","format":"ENV","targetPath":".env","enabled":true,"sort":0}
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.anchor").value("DEPLOY"))
            .andExpect(jsonPath("$.template").doesNotExist());
    }

    @Test
    void requiresTemplateForCustomFormat() throws Exception {
        long p = createProject("Cfg Custom");

        mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"custom","format":"CUSTOM","targetPath":"config/x.yml","enabled":true,"sort":0}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("TEMPLATE_REQUIRED"));
    }

    @Test
    void clearsTemplateForNonCustomFormat() throws Exception {
        long p = createProject("Cfg Clear");
        String body = mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"app-yml","format":"YML","anchor":"DEPLOY",
                     "targetPath":"config/application-prod.yml","template":"ignored","enabled":true,"sort":0}
                    """))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();

        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));
        mvc.perform(get("/api/projects/" + p + "/config-outputs"))
            .andExpect(jsonPath("$[0].template").doesNotExist())
            .andExpect(jsonPath("$[0].id").value(id));
    }

    @Test
    void rejectsInvalidTargetPath() throws Exception {
        long p = createProject("Cfg BadPath");

        mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"bad","format":"ENV","targetPath":"../outside/.env","enabled":true,"sort":0}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_PATH"));
    }

    @Test
    void updatesOutput() throws Exception {
        long p = createProject("Cfg Update");
        String body = mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"a","format":"ENV","targetPath":".env","enabled":true,"sort":0}
                    """))
            .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));

        mvc.perform(put("/api/projects/" + p + "/config-outputs/" + id)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"a2","format":"YML","anchor":"BUILD",
                     "targetPath":"src/main/resources/application-prod.yml","enabled":false,"sort":1}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("a2"))
            .andExpect(jsonPath("$.anchor").value("BUILD"))
            .andExpect(jsonPath("$.enabled").value(false));
    }

    @Test
    void storesTemplateForCustomFormat() throws Exception {
        long p = createProject("Cfg CustomOk");

        mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"c","format":"CUSTOM","targetPath":"config/x.env",
                     "template":"A={{a.b}}","enabled":true,"sort":0}
                    """))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.template").value("A={{a.b}}"));
    }

    @Test
    void switchingFromCustomToEnvClearsTemplate() throws Exception {
        long p = createProject("Cfg Downgrade");
        String body = mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"c","format":"CUSTOM","targetPath":"config/x.env",
                     "template":"A={{a.b}}","enabled":true,"sort":0}
                    """))
            .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));

        mvc.perform(put("/api/projects/" + p + "/config-outputs/" + id)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"c","format":"ENV","targetPath":".env","enabled":true,"sort":0}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.template").doesNotExist());
    }

    @Test
    void duplicateNameIs409Not500() throws Exception {
        long p = createProject("Cfg Dup");
        mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"same","format":"ENV","targetPath":".env","enabled":true,"sort":0}
                    """))
            .andExpect(status().isCreated());

        mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"same","format":"ENV","targetPath":".env2","enabled":true,"sort":1}
                    """))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("CONFIG_OUTPUT_NAME_TAKEN"));
    }

    @Test
    void deletesOutputWith204() throws Exception {
        long p = createProject("Cfg Delete");
        String body = mvc.perform(post("/api/projects/" + p + "/config-outputs")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"d","format":"ENV","targetPath":".env","enabled":true,"sort":0}
                    """))
            .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));

        mvc.perform(delete("/api/projects/" + p + "/config-outputs/" + id))
            .andExpect(status().isNoContent());
    }

    @Test
    void missingProjectIs404() throws Exception {
        mvc.perform(get("/api/projects/999/config-outputs"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("PROJECT_NOT_FOUND"));
    }

    @Test
    void ordersBySortThenId() throws Exception {
        long p = createProject("Cfg Order");
        for (String[] row : new String[][] {{"b", "2"}, {"a", "1"}, {"c", "0"}}) {
            mvc.perform(post("/api/projects/" + p + "/config-outputs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"name":"%s","format":"ENV","targetPath":".env-%s","enabled":true,"sort":%s}
                        """.formatted(row[0], row[0], row[1])))
                .andExpect(status().isCreated());
        }

        mvc.perform(get("/api/projects/" + p + "/config-outputs"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].name").value("c"))
            .andExpect(jsonPath("$[1].name").value("a"))
            .andExpect(jsonPath("$[2].name").value("b"));
    }
}
