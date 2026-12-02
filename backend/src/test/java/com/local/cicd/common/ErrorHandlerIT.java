package com.local.cicd.common;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@AutoConfigureMockMvc
@Import(ErrorHandlerIT.BoomController.class)
class ErrorHandlerIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Test
    void mapsApiExceptionToJsonBody() throws Exception {
        mvc.perform(get("/test/boom"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.status").value(404))
            .andExpect(jsonPath("$.code").value("THING_NOT_FOUND"))
            .andExpect(jsonPath("$.message").value("no such thing"));
    }

    @RestController
    static class BoomController {
        @GetMapping("/test/boom")
        void boom() {
            throw ApiException.notFound("THING_NOT_FOUND", "no such thing");
        }
    }
}
