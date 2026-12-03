package com.local.cicd.webhook;

import com.local.cicd.build.Build;
import com.local.cicd.common.ApiException;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import com.local.cicd.project.ProjectSettingsResolver;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class WebhookService {

    private static final Logger log = LoggerFactory.getLogger(WebhookService.class);

    private static final String PUSH_EVENT = "push";
    private static final String MASTER = "master";
    private static final int MAX_LOG_FIELD = 200;

    private final ProjectRepository projects;
    private final ProjectSettingsResolver settingsResolver;
    private final WebhookTokens tokens;
    private final SignatureVerifier signatures;
    private final GitHubPushParser parser;
    private final WebhookDeliveryStore deliveries;
    private final SuccessfulBuildLookup successfulBuilds;
    private final WebhookBuildLauncher launcher;

    public WebhookService(ProjectRepository projects, ProjectSettingsResolver settingsResolver,
                          WebhookTokens tokens, SignatureVerifier signatures,
                          GitHubPushParser parser, WebhookDeliveryStore deliveries,
                          SuccessfulBuildLookup successfulBuilds, WebhookBuildLauncher launcher) {
        this.projects = projects;
        this.settingsResolver = settingsResolver;
        this.tokens = tokens;
        this.signatures = signatures;
        this.parser = parser;
        this.deliveries = deliveries;
        this.successfulBuilds = successfulBuilds;
        this.launcher = launcher;
    }

    public WebhookOutcome handle(WebhookInvocation call) {
        String slug = call.slug();
        Project project = projects.findBySlug(slug)
            .orElseThrow(() -> ApiException.notFound("PROJECT_NOT_FOUND", "项目不存在: " + slug));

        if (!tokens.matches(project.getSlug(), call.token())) {
            log.warn("webhook 拒绝 slug={} reason=token delivery={}",
                project.getSlug(), safe(call.headers().deliveryId()));
            throw unauthorized();
        }

        String signature = call.headers().signature256();
        if (signature != null
            && !signatures.verifyGitHub(call.body(), signature, tokens.tokenFor(project.getSlug()))) {
            log.warn("webhook 拒绝 slug={} reason=signature delivery={}",
                project.getSlug(), safe(call.headers().deliveryId()));
            throw unauthorized();
        }

        if (call.body() == null || call.body().length == 0) {
            throw new WebhookPayloadException("webhook body 为空");
        }

        String event = call.headers().event();
        if (event == null || !PUSH_EVENT.equals(event.trim().toLowerCase(Locale.ROOT))) {
            log.info("webhook 忽略 slug={} reason=not_push event={}",
                project.getSlug(), safe(event));
            return WebhookOutcome.skipped();
        }

        WebhookEvent push = parser.parse(call.body());
        if (push.deleted() || push.branch() == null) {
            log.info("webhook 忽略 slug={} reason={}", project.getSlug(),
                push.deleted() ? "deleted_ref" : "not_branch_ref");
            return WebhookOutcome.skipped();
        }
        if (!acceptedBranches(project).contains(push.branch())) {
            log.info("webhook 忽略 slug={} reason=branch branch={}",
                project.getSlug(), safe(push.branch()));
            return WebhookOutcome.skipped();
        }

        String deliveryId = WebhookDeliveryIds.of(call.headers(), call.body());
        if (!deliveries.tryRecord(project.getId(), deliveryId)) {
            log.info("webhook 忽略 slug={} reason=duplicate delivery={}",
                project.getSlug(), safe(deliveryId));
            return WebhookOutcome.skipped();
        }

        if (successfulBuilds.existsFor(project.getId(), push.commitSha())) {
            log.info("webhook 忽略 slug={} reason=commit_already_built commit={}",
                project.getSlug(), shortSha(push.commitSha()));
            return WebhookOutcome.skipped();
        }

        Build build;
        try {
            build = launcher.launch(project, push);
        } catch (ApiException e) {
            if ("BUILD_ALREADY_RUNNING".equals(e.code())) {
                log.info("webhook 忽略 slug={} reason=already_running", project.getSlug());
                return WebhookOutcome.skipped();
            }
            deliveries.forget(project.getId(), deliveryId);
            throw e;
        } catch (RuntimeException e) {
            deliveries.forget(project.getId(), deliveryId);
            throw e;
        }

        log.info("webhook 触发 slug={} branch={} commit={} buildNo={}",
            project.getSlug(), push.branch(), shortSha(push.commitSha()), build.getBuildNo());
        return WebhookOutcome.triggered(build.getId(), build.getBuildNo());
    }

    /**
     * 显式配了 default_branch 就只认它；没配（用约定）时 main 与 master 都收，
     * 与 M2 的 "main 不存在则 master" checkout 回退保持一致。
     */
    private Set<String> acceptedBranches(Project project) {
        String configured = project.getDefaultBranch();
        if (configured != null && !configured.isBlank()) {
            return Set.of(configured.trim());
        }
        return Set.of(settingsResolver.resolve(project, null).branch(), MASTER);
    }

    private static ApiException unauthorized() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "WEBHOOK_UNAUTHORIZED",
            "webhook 校验失败");
    }

    private static String shortSha(String sha) {
        return sha == null || sha.length() <= 7 ? sha : sha.substring(0, 7);
    }

    /** 日志字段清洗：去控制字符、截断，避免请求头被用作日志注入载体。 */
    private static String safe(String value) {
        if (value == null) {
            return "-";
        }
        StringBuilder out = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            out.append(c < 0x20 || c == 0x7f ? '_' : c);
            if (out.length() >= MAX_LOG_FIELD) {
                break;
            }
        }
        return out.toString();
    }
}
