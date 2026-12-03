package com.local.cicd.webhook;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.local.cicd.build.Build;
import com.local.cicd.build.BuildService;
import com.local.cicd.build.TriggerType;
import com.local.cicd.support.AbstractIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class WebhookControllerIT extends AbstractIntegrationTest {

    private static final String SHA = "9f1c2b3d4e5f60718293a4b5c6d7e8f901234567";

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    /**
     * 不用 @MockBean：BuildDispatcher.onStartup() 会调用 buildService.recover()，
     * Mockito 默认返回 null 导致上下文启动 NPE。@SpyBean 让真实 recover() 在空 H2 上
     * 安全返回，同时 setUp 里仍把 create() 打桩，测试语义不变。
     */
    @SpyBean
    BuildService buildService;

    private long projectId;
    private String slug;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        reset(buildService);
        Build build = mock(Build.class);
        when(build.getId()).thenReturn(77L);
        when(build.getBuildNo()).thenReturn(3);
        // SpyBean 必须用 doReturn：when(spy.create(...)) 会真的调用一次真实方法。
        doReturn(build).when(buildService)
            .create(anyLong(), any(), eq(TriggerType.WEBHOOK), anyString());

        String created = mvc.perform(post("/api/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Hook " + UUID.randomUUID()
                    + "\",\"repoUrl\":\"https://example.com/hook.git\",\"defaultBranch\":\"main\"}"))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        projectId = mapper.readTree(created).get("id").asLong();
        slug = mapper.readTree(created).get("slug").asText();

        String config = mvc.perform(get("/api/projects/" + projectId + "/webhook"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.branch").value("main"))
            .andReturn().getResponse().getContentAsString();
        token = mapper.readTree(config).get("token").asText();
        org.assertj.core.api.Assertions.assertThat(token).hasSize(32);
    }

    /** 用字节数组喂 MockMvc：content(String) 会按容器默认字符集转码，破坏原始字节。 */
    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder postHook(
            String pathToken, String body) {
        return post("/api/webhooks/" + slug + "/" + pathToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body.getBytes(StandardCharsets.UTF_8));
    }

    private String push(String branch) {
        return """
            {"ref":"refs/heads/%s","after":"%s","deleted":false,
             "head_commit":{"message":"feat: webhook\\n\\nbody"},"pusher":{"name":"octocat"}}
            """.formatted(branch, SHA);
    }

    private String sign(byte[] body) throws Exception {
        return "sha256=" + java.util.HexFormat.of().formatHex(
            SignatureVerifier.hmac(body, token));
    }

    @Test
    void rejectsWrongToken() throws Exception {
        mvc.perform(postHook("wrong-token", push("main")))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("WEBHOOK_UNAUTHORIZED"));

        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void rejectsBadSignatureEvenWithCorrectToken() throws Exception {
        mvc.perform(postHook(token, push("main"))
                .header("X-GitHub-Event", "push")
                .header("X-Hub-Signature-256", "sha256=" + "0".repeat(64))
                .header("X-GitHub-Delivery", UUID.randomUUID().toString()))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("WEBHOOK_UNAUTHORIZED"));

        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void acceptsValidSignatureOverRawBytes() throws Exception {
        byte[] body = push("main").getBytes(StandardCharsets.UTF_8);

        mvc.perform(postHook(token, push("main"))
                .header("X-GitHub-Event", "push")
                .header("X-Hub-Signature-256", sign(body))
                .header("X-GitHub-Delivery", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accepted").value(true))
            .andExpect(jsonPath("$.buildId").value(77))
            .andExpect(jsonPath("$.buildNo").value(3));

        verify(buildService, times(1)).create(anyLong(), any(), eq(TriggerType.WEBHOOK), anyString());
    }

    @Test
    void triggersBuildWithTokenOnly() throws Exception {
        mvc.perform(postHook(token, push("main"))
                .header("X-GitHub-Event", "push")
                .header("X-GitHub-Delivery", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accepted").value(true));
    }

    @Test
    void ignoresNonPushEvent() throws Exception {
        mvc.perform(postHook(token, "{\"zen\":\"Keep it simple.\"}")
                .header("X-GitHub-Event", "ping"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ignored").value(true));

        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void ignoresBranchMismatch() throws Exception {
        mvc.perform(postHook(token, push("develop"))
                .header("X-GitHub-Event", "push")
                .header("X-GitHub-Delivery", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ignored").value(true));

        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void deduplicatesSameDelivery() throws Exception {
        String delivery = UUID.randomUUID().toString();

        mvc.perform(postHook(token, push("main"))
                .header("X-GitHub-Event", "push")
                .header("X-GitHub-Delivery", delivery))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accepted").value(true));

        mvc.perform(postHook(token, push("main"))
                .header("X-GitHub-Event", "push")
                .header("X-GitHub-Delivery", delivery))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ignored").value(true));

        verify(buildService, times(1)).create(anyLong(), any(), eq(TriggerType.WEBHOOK), anyString());
    }

    @Test
    void rejectsEmptyBodyWith400() throws Exception {
        mvc.perform(post("/api/webhooks/" + slug + "/" + token)
                .contentType(MediaType.APPLICATION_JSON))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void returns404ForUnknownSlug() throws Exception {
        mvc.perform(post("/api/webhooks/ghost/" + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(push("main").getBytes(StandardCharsets.UTF_8)))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("PROJECT_NOT_FOUND"));
    }

    @Test
    void exposesWebhookUrlWithToken() throws Exception {
        String body = mvc.perform(get("/api/projects/" + projectId + "/webhook"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.path").value("/api/webhooks/" + slug + "/" + token))
            .andExpect(jsonPath("$.token").value(token))
            .andReturn().getResponse().getContentAsString();

        org.assertj.core.api.Assertions.assertThat(mapper.readTree(body).get("url").asText())
            .endsWith("/api/webhooks/" + slug + "/" + token);
    }
}
