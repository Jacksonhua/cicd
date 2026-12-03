package com.local.cicd.webhook;

import java.time.LocalDateTime;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * webhook_delivery 只在 M6 写。刻意不加 @Transactional：走 autocommit，
 * 唯一键冲突不会污染上层的 JPA 事务，也不需要 REQUIRES_NEW 那种绕路写法。
 */
@Component
public class WebhookDeliveryStore {

    private static final String INSERT = """
        INSERT INTO webhook_delivery (project_id, delivery_id, received_at)
        VALUES (?, ?, ?)
        """;

    private static final String DELETE = """
        DELETE FROM webhook_delivery WHERE project_id = ? AND delivery_id = ?
        """;

    private final JdbcTemplate jdbc;

    public WebhookDeliveryStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true = 首次投递；false = 重复投递（唯一键冲突） */
    public boolean tryRecord(long projectId, String deliveryId) {
        try {
            jdbc.update(INSERT, projectId, deliveryId, LocalDateTime.now());
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    /** 构建创建失败时撤销记账，让 GitHub 的重投有意义。 */
    public void forget(long projectId, String deliveryId) {
        jdbc.update(DELETE, projectId, deliveryId);
    }
}
