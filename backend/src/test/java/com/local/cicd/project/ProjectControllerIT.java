package com.local.cicd.project;

import static org.hamcrest.Matchers.hasItem;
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

class ProjectControllerIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    private String createBody(String name) {
        return """
            {"name":"%s","repoUrl":"https://example.com/demo.git"}
            """.formatted(name);
    }

    @Test
    void createsProjectWithGeneratedSlug() throws Exception {
        mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content(createBody("My Shop API")))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.slug").value("my-shop-api"))
            .andExpect(jsonPath("$.name").value("My Shop API"));
    }

    @Test
    void deduplicatesSlugForSameName() throws Exception {
        mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content(createBody("Same Name"))).andExpect(status().isCreated());
        mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content(createBody("Same Name")))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.slug").value("same-name-2"));
    }

    @Test
    void rejectsMissingRepoUrl() throws Exception {
        mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"No Repo"}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void updatesAndReadsBackEmptyFieldsAsNull() throws Exception {
        String body = mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content(createBody("Upd")))
            .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));

        mvc.perform(put("/api/projects/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"Upd","repoUrl":"https://example.com/upd.git","envName":"prod"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.defaultBranch").doesNotExist())
            .andExpect(jsonPath("$.envName").value("prod"));

        mvc.perform(get("/api/projects/" + id))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.repoUrl").value("https://example.com/upd.git"));
    }

    @Test
    void deletesProject() throws Exception {
        String body = mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content(createBody("Del")))
            .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));

        mvc.perform(delete("/api/projects/" + id)).andExpect(status().isNoContent());
        mvc.perform(get("/api/projects/" + id))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("PROJECT_NOT_FOUND"));
    }

    @Test
    void rejectsUnknownGitCredential() throws Exception {
        mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"Bad Cred","repoUrl":"https://example.com/x.git","gitCredentialId":999}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("PROJECT_REFERENCE_INVALID"));
    }

    @Test
    void rejectsUnknownRegistry() throws Exception {
        mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"Bad Registry","repoUrl":"https://example.com/x.git","registryId":999}
                    """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("PROJECT_REFERENCE_INVALID"));
    }

    @Test
    void keepsSlugWhenProjectIsRenamed() throws Exception {
        String body = mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content(createBody("Foo")))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.slug").value("foo"))
            .andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(body.replaceAll(".*\"id\":(\\d+).*", "$1"));

        mvc.perform(put("/api/projects/" + id).contentType(MediaType.APPLICATION_JSON)
                .content(createBody("Bar")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("Bar"))
            .andExpect(jsonPath("$.slug").value("foo"));
    }

    @Test
    void listsProjects() throws Exception {
        mvc.perform(post("/api/projects").contentType(MediaType.APPLICATION_JSON)
                .content(createBody("List A"))).andExpect(status().isCreated());

        mvc.perform(get("/api/projects"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[*].name").value(hasItem("List A")));
    }
}
