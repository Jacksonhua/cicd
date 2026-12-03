package com.local.cicd.retention;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "cicd.retention-enabled", havingValue = "true",
    matchIfMissing = true)
public class RetentionScheduler {

    private static final Logger log = LoggerFactory.getLogger(RetentionScheduler.class);

    private final RetentionService service;

    public RetentionScheduler(RetentionService service) {
        this.service = service;
    }

    /** 每天 03:30（服务器本地时区）。cron 可通过 cicd.retention-cron 覆盖。 */
    @Scheduled(cron = "${cicd.retention-cron:0 30 3 * * *}")
    public void daily() {
        RetentionReport report = service.runOnce();
        if (!report.clean()) {
            log.warn("保留策略有失败项: {}", report.errors());
        }
    }
}
