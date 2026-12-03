package com.local.cicd.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class GitHubPushParserTest {

    private final GitHubPushParser parser = new GitHubPushParser(new ObjectMapper());

    private WebhookEvent parse(String json) {
        return parser.parse(json.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void parsesBranchCommitAndFirstLineOfMessage() {
        WebhookEvent event = parse("""
            {"ref":"refs/heads/main","after":"9f1c2b3d4e5f60718293a4b5c6d7e8f901234567",
             "deleted":false,
             "head_commit":{"message":"feat: 加订单接口\\n\\n第二段说明"},
             "pusher":{"name":"octocat"}}
            """);

        assertThat(event.branch()).isEqualTo("main");
        assertThat(event.commitSha()).isEqualTo("9f1c2b3d4e5f60718293a4b5c6d7e8f901234567");
        assertThat(event.commitMessage()).isEqualTo("feat: 加订单接口");
        assertThat(event.pusher()).isEqualTo("octocat");
        assertThat(event.deleted()).isFalse();
    }

    @Test
    void marksZeroShaAsDeleted() {
        WebhookEvent event = parse("""
            {"ref":"refs/heads/main","after":"0000000000000000000000000000000000000000",
             "deleted":true}
            """);

        assertThat(event.deleted()).isTrue();
        assertThat(event.commitMessage()).isNull();
    }

    @Test
    void keepsNullBranchForTagRefs() {
        WebhookEvent event = parse("""
            {"ref":"refs/tags/v1.0.0","after":"9f1c2b3d4e5f60718293a4b5c6d7e8f901234567"}
            """);

        assertThat(event.branch()).isNull();
        assertThat(event.deleted()).isFalse();
    }

    @Test
    void fallsBackToSenderLogin() {
        WebhookEvent event = parse("""
            {"ref":"refs/heads/main","after":"9f1c2b3d4e5f60718293a4b5c6d7e8f901234567",
             "sender":{"login":"ci-bot"}}
            """);

        assertThat(event.pusher()).isEqualTo("ci-bot");
    }

    @Test
    void failsOnMalformedPayload() {
        assertThatThrownBy(() -> parse("not json"))
            .isInstanceOf(WebhookPayloadException.class);
        assertThatThrownBy(() -> parse("{\"ref\":\"refs/heads/main\",\"after\":\"zzz\"}"))
            .isInstanceOf(WebhookPayloadException.class)
            .hasMessageContaining("after");
        assertThatThrownBy(() -> parser.parse(new byte[0]))
            .isInstanceOf(WebhookPayloadException.class);
    }
}
