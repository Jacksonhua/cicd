package com.local.cicd.settings;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class SettingsControllerIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    /** 每个用例从"全用约定"开始，避免共享容器里的状态互相影响。 */
    @BeforeEach
    void resetOverrides() throws Exception {
        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isOk());
    }

    @Test
    void returnsDefaultsWithEmptyStoredValues() throws Exception {
        mvc.perform(get("/api/settings"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.effective.maxConcurrentBuilds").value(2))
            .andExpect(jsonPath("$.effective.logRetentionDays").value(30))
            .andExpect(jsonPath("$.effective.workspaceRetention").value(5))
            .andExpect(jsonPath("$.effective.tagTimezone").value("Asia/Shanghai"))
            .andExpect(jsonPath("$.stored.maxConcurrentBuilds").doesNotExist())
            .andExpect(jsonPath("$.home").isNotEmpty());
    }

    @Test
    void storesOverridesAndReportsThemAsEffective() throws Exception {
        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"maxConcurrentBuilds":4,"logRetentionDays":7,"workspaceRetention":2,
                 "serverBaseUrl":"http://ci.internal","tagTimezone":"UTC"}
                """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.stored.maxConcurrentBuilds").value(4))
            .andExpect(jsonPath("$.effective.maxConcurrentBuilds").value(4))
            .andExpect(jsonPath("$.effective.logRetentionDays").value(7))
            .andExpect(jsonPath("$.effective.workspaceRetention").value(2))
            .andExpect(jsonPath("$.effective.serverBaseUrl").value("http://ci.internal"))
            .andExpect(jsonPath("$.effective.tagTimezone").value("UTC"));

        mvc.perform(get("/api/settings"))
            .andExpect(jsonPath("$.effective.maxConcurrentBuilds").value(4));
    }

    @Test
    void putReplacesWholeDocumentSoOmittedFieldsFallBack() throws Exception {
        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"maxConcurrentBuilds":4,"logRetentionDays":7}
                """))
            .andExpect(jsonPath("$.effective.maxConcurrentBuilds").value(4));

        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"tagTimezone":"UTC"}
                """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.stored.maxConcurrentBuilds").doesNotExist())
            .andExpect(jsonPath("$.effective.maxConcurrentBuilds").value(2))
            .andExpect(jsonPath("$.effective.tagTimezone").value("UTC"));
    }

    @Test
    void stripsTrailingSlashFromBaseUrl() throws Exception {
        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"serverBaseUrl":"http://ci.internal/"}
                """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.effective.serverBaseUrl").value("http://ci.internal"));
    }

    @Test
    void rejectsOutOfRangeConcurrency() throws Exception {
        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"maxConcurrentBuilds":0}
                """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void rejectsUnknownTimezone() throws Exception {
        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"tagTimezone":"Mars/Olympus"}
                """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.message").value(
                org.hamcrest.Matchers.containsString("时区")));
    }

    @Test
    void rejectsNonHttpBaseUrl() throws Exception {
        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"serverBaseUrl":"ftp://ci.internal"}
                """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"serverBaseUrl":"http://ci.internal/api"}
                """))
            .andExpect(status().isBadRequest());
    }
}
