package com.local.cicd.webhook;

import com.local.cicd.webhook.dto.AcceptedResponse;
import com.local.cicd.webhook.dto.IgnoredResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/webhooks")
public class WebhookController {

    private final WebhookService service;

    public WebhookController(WebhookService service) {
        this.service = service;
    }

    /**
     * 这个端点免认证（nginx 显式跳过统一认证），token / 签名是唯一防线。
     * body 用 byte[] 接收：HMAC 必须对原始字节验签，不能让 Jackson 先解析。
     */
    @PostMapping("/{slug}/{token}")
    public ResponseEntity<?> receive(
            @PathVariable String slug,
            @PathVariable String token,
            @RequestHeader(value = "X-GitHub-Event", required = false) String githubEvent,
            @RequestHeader(value = "X-GitHub-Delivery", required = false) String githubDelivery,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
            @RequestHeader(value = "X-Gitlab-Event-UUID", required = false) String gitlabUuid,
            @RequestBody(required = false) byte[] body) {

        WebhookOutcome outcome = service.handle(new WebhookInvocation(slug, token,
            new WebhookHeaders(githubEvent, signature, githubDelivery, gitlabUuid), body));

        if (outcome.ignored()) {
            return ResponseEntity.ok(new IgnoredResponse(true));
        }
        return ResponseEntity.ok(new AcceptedResponse(true, outcome.buildId(), outcome.buildNo()));
    }
}
