package com.local.cicd.webhook;

/** 一次 webhook 调用的全部输入；body 保持原始字节，验签必须用它。 */
public record WebhookInvocation(String slug, String token, WebhookHeaders headers, byte[] body) {
}
