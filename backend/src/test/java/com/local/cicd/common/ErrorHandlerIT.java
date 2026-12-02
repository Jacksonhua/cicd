package com.local.cicd.common;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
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

    @Test
    void unknownPathIs404Not500() throws Exception {
        mvc.perform(get("/definitely/not/here"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void unsupportedMethodIs405Not500() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/test/boom"))
            .andExpect(status().isMethodNotAllowed())
            .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void validationFailureIs400WithStableMessage() throws Exception {
        mvc.perform(post("/test/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"\",\"size\":0}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.message",
                containsString("name")))
            .andExpect(jsonPath("$.message",
                containsString("size")));
    }

    @Test
    void malformedJsonIs400Not500() throws Exception {
        mvc.perform(post("/test/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{not json"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("MALFORMED_JSON"));
    }

    @Test
    void wrongContentTypeIs415Not500() throws Exception {
        mvc.perform(post("/test/validate")
                .contentType(MediaType.TEXT_PLAIN)
                .content("plain"))
            .andExpect(status().isUnsupportedMediaType())
            .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    @Test
    void unexpectedExceptionDoesNotLeakInternals() throws Exception {
        mvc.perform(get("/test/explode"))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
            .andExpect(jsonPath("$.message").value("服务器内部错误"))
            .andExpect(jsonPath("$.message", not(containsString("hunter2"))));
    }

    record DemoRequest(
        @jakarta.validation.constraints.NotBlank String name,
        @jakarta.validation.constraints.Min(1) int size) {
    }

    @RestController
    static class BoomController {
        @GetMapping("/test/boom")
        void boom() {
            throw ApiException.notFound("THING_NOT_FOUND", "no such thing");
        }

        @GetMapping("/test/explode")
        void explode() {
            throw new IllegalStateException("db password is hunter2");
        }

        @PostMapping(value = "/test/validate",
            consumes = MediaType.APPLICATION_JSON_VALUE)
        void validate(@jakarta.validation.Valid @RequestBody DemoRequest request) {
        }
    }
}
