package com.local.cicd.webhook;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class GitHubPushParser {

    private static final Pattern SHA = Pattern.compile("[0-9a-f]{7,40}");
    private static final Pattern ZERO_SHA = Pattern.compile("0{7,40}");
    private static final String HEADS_PREFIX = "refs/heads/";
    private static final int MAX_MESSAGE = 512;
    private static final int MAX_PUSHER = 100;

    private final ObjectMapper mapper;

    public GitHubPushParser(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public WebhookEvent parse(byte[] body) {
        if (body == null || body.length == 0) {
            throw new WebhookPayloadException("webhook body 为空");
        }
        JsonNode root;
        try {
            root = mapper.readTree(body);
        } catch (IOException e) {
            throw new WebhookPayloadException("webhook body 不是合法 JSON", e);
        }
        if (root == null || !root.isObject()) {
            throw new WebhookPayloadException("webhook body 不是 JSON 对象");
        }

        String ref = text(root, "ref");
        String after = text(root, "after");
        boolean deleted = root.path("deleted").asBoolean(false)
            || (after != null && ZERO_SHA.matcher(after).matches());

        String branch = ref != null && ref.startsWith(HEADS_PREFIX)
            ? ref.substring(HEADS_PREFIX.length())
            : null;

        String sha = after != null && SHA.matcher(after).matches() ? after : null;
        if (!deleted && sha == null) {
            throw new WebhookPayloadException("push 事件缺少合法的 after 提交号");
        }

        String message = firstLine(text(root.path("head_commit"), "message"));
        String pusher = firstNonBlank(
            truncate(text(root.path("pusher"), "name"), MAX_PUSHER),
            truncate(text(root.path("sender"), "login"), MAX_PUSHER));

        return new WebhookEvent(branch, sha, truncate(message, MAX_MESSAGE), pusher, deleted);
    }

    private static String firstLine(String value) {
        if (value == null) {
            return null;
        }
        int cut = value.indexOf('\n');
        String line = cut < 0 ? value : value.substring(0, cut);
        return line.strip();
    }

    private static String text(JsonNode parent, String field) {
        JsonNode node = parent.path(field);
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        String value = node.asText();
        return value.isBlank() ? null : value;
    }

    private static String firstNonBlank(String first, String second) {
        return first != null ? first : second;
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
