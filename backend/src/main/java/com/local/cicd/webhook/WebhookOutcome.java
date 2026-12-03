package com.local.cicd.webhook;

public record WebhookOutcome(boolean ignored, Long buildId, Integer buildNo) {

    /** 静态工厂不能叫 ignored()：与 record 生成的 ignored() 访问器签名冲突。 */
    public static WebhookOutcome skipped() {
        return new WebhookOutcome(true, null, null);
    }

    public static WebhookOutcome triggered(long buildId, int buildNo) {
        return new WebhookOutcome(false, buildId, buildNo);
    }
}
