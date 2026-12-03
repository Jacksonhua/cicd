package com.local.cicd.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.local.cicd.build.Build;
import com.local.cicd.build.BuildService;
import com.local.cicd.build.TriggerType;
import com.local.cicd.common.ApiException;
import com.local.cicd.common.SecretCipher;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.support.TestProperties;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WebhookServiceTest {

    private static final String KEY = "Y2ljZC10ZXN0LWtleS0wMTIzNDU2Nzg5YWJjZGVmZ2g=";
    private static final String SHA = "9f1c2b3d4e5f60718293a4b5c6d7e8f901234567";

    private ProjectRepository projects;
    private WebhookDeliveryStore deliveries;
    private SuccessfulBuildLookup successfulBuilds;
    private BuildService buildService;
    private WebhookTokens tokens;
    private WebhookService service;
    private Project project;

    @BeforeEach
    void setUp() {
        projects = mock(ProjectRepository.class);
        deliveries = mock(WebhookDeliveryStore.class);
        successfulBuilds = mock(SuccessfulBuildLookup.class);
        buildService = mock(BuildService.class);

        tokens = new WebhookTokens(new SecretCipher(TestProperties.at(Path.of("/tmp"))));
        service = new WebhookService(projects, new ProjectSettingsResolver(), tokens,
            new SignatureVerifier(), new GitHubPushParser(new ObjectMapper()),
            deliveries, successfulBuilds, new WebhookBuildLauncher(buildService));

        project = new Project();
        project.setId(1L);
        project.setName("Hook Demo");
        project.setSlug("hook-demo");
        project.setRepoUrl("https://example.com/hook.git");

        when(projects.findBySlug("hook-demo")).thenReturn(Optional.of(project));
        when(deliveries.tryRecord(anyLong(), anyString())).thenReturn(true);
        when(successfulBuilds.existsFor(anyLong(), anyString())).thenReturn(false);
    }

    private WebhookInvocation call(String event, String token, String body, String deliveryId) {
        return new WebhookInvocation("hook-demo", token,
            new WebhookHeaders(event, null, deliveryId, null),
            body.getBytes(StandardCharsets.UTF_8));
    }

    private String push(String branch, String sha) {
        return """
            {"ref":"refs/heads/%s","after":"%s","deleted":false,
             "head_commit":{"message":"feat: x"},"pusher":{"name":"octocat"}}
            """.formatted(branch, sha);
    }

    private Build stubCreatedBuild() {
        Build build = mock(Build.class);
        when(build.getId()).thenReturn(77L);
        when(build.getBuildNo()).thenReturn(3);
        when(buildService.create(anyLong(), any(), eq(TriggerType.WEBHOOK), anyString()))
            .thenReturn(build);
        return build;
    }

    @Test
    void rejectsWrongTokenWithUnauthorized() {
        assertThatThrownBy(() -> service.handle(
            call("push", "wrong", push("main", SHA), "d-1")))
            .isInstanceOf(ApiException.class)
            .satisfies(e -> {
                ApiException api = (ApiException) e;
                assertThat(api.code()).isEqualTo("WEBHOOK_UNAUTHORIZED");
                assertThat(api.status().value()).isEqualTo(401);
            });

        verify(deliveries, never()).tryRecord(anyLong(), anyString());
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void rejectsBadSignatureWhenHeaderPresent() {
        String token = tokens.tokenFor("hook-demo");
        WebhookInvocation badSignature = new WebhookInvocation("hook-demo", token,
            new WebhookHeaders("push", "sha256=" + "0".repeat(64), "d-2", null),
            push("main", SHA).getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> service.handle(badSignature))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("webhook");
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void acceptsGoodSignatureOverRawBody() throws Exception {
        String token = tokens.tokenFor("hook-demo");
        byte[] body = push("main", SHA).getBytes(StandardCharsets.UTF_8);
        String signature = "sha256=" + java.util.HexFormat.of().formatHex(
            SignatureVerifier.hmac(body, token));
        stubCreatedBuild();

        WebhookOutcome outcome = service.handle(new WebhookInvocation("hook-demo", token,
            new WebhookHeaders("push", signature, "d-3", null), body));

        assertThat(outcome.ignored()).isFalse();
        assertThat(outcome.buildId()).isEqualTo(77L);
        assertThat(outcome.buildNo()).isEqualTo(3);
    }

    @Test
    void ignoresNonPushEvent() {
        String token = tokens.tokenFor("hook-demo");

        WebhookOutcome outcome = service.handle(
            call("ping", token, "{\"zen\":\"hi\"}", "d-4"));

        assertThat(outcome.ignored()).isTrue();
        verify(deliveries, never()).tryRecord(anyLong(), anyString());
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void ignoresBranchMismatch() {
        String token = tokens.tokenFor("hook-demo");

        WebhookOutcome outcome = service.handle(
            call("push", token, push("develop", SHA), "d-5"));

        assertThat(outcome.ignored()).isTrue();
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void acceptsMasterWhenDefaultBranchIsConvention() {
        String token = tokens.tokenFor("hook-demo");
        stubCreatedBuild();

        WebhookOutcome outcome = service.handle(
            call("push", token, push("master", SHA), "d-6"));

        assertThat(outcome.ignored()).isFalse();
    }

    @Test
    void rejectsMasterWhenDefaultBranchIsExplicit() {
        project.setDefaultBranch("develop");
        String token = tokens.tokenFor("hook-demo");

        assertThat(service.handle(call("push", token, push("master", SHA), "d-7")).ignored())
            .isTrue();
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void ignoresDuplicateDelivery() {
        when(deliveries.tryRecord(1L, "d-8")).thenReturn(false);
        String token = tokens.tokenFor("hook-demo");

        assertThat(service.handle(call("push", token, push("main", SHA), "d-8")).ignored())
            .isTrue();
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void ignoresCommitThatAlreadySucceeded() {
        when(successfulBuilds.existsFor(1L, SHA)).thenReturn(true);
        String token = tokens.tokenFor("hook-demo");

        assertThat(service.handle(call("push", token, push("main", SHA), "d-9")).ignored())
            .isTrue();
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void ignoresBuildAlreadyRunning() {
        when(buildService.create(anyLong(), any(), any(), anyString()))
            .thenThrow(ApiException.conflict("BUILD_ALREADY_RUNNING", "同项目已有构建在跑"));
        String token = tokens.tokenFor("hook-demo");

        assertThat(service.handle(call("push", token, push("main", SHA), "d-10")).ignored())
            .isTrue();
    }

    @Test
    void forgetsDeliveryWhenBuildCreationFails() {
        when(buildService.create(anyLong(), any(), any(), anyString()))
            .thenThrow(ApiException.conflict("PREFLIGHT_FAILED", "docker 未就绪"));
        String token = tokens.tokenFor("hook-demo");

        assertThatThrownBy(() -> service.handle(call("push", token, push("main", SHA), "d-11")))
            .isInstanceOf(ApiException.class);

        verify(deliveries).forget(1L, "d-11");
    }

    @Test
    void ignoresDeletedBranchPush() {
        String token = tokens.tokenFor("hook-demo");
        String body = """
            {"ref":"refs/heads/main","after":"%s","deleted":true}
            """.formatted(SHA);

        assertThat(service.handle(call("push", token, body, "d-12")).ignored()).isTrue();
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void returnsNotFoundForUnknownSlug() {
        assertThatThrownBy(() -> service.handle(new WebhookInvocation("ghost", "t",
            new WebhookHeaders("push", null, "d-13", null), push("main", SHA).getBytes())))
            .isInstanceOf(ApiException.class)
            .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("PROJECT_NOT_FOUND"));
    }
}
