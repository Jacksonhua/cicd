package com.local.cicd.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import org.junit.jupiter.api.MethodOrderer.OrderAnnotation;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

@TestMethodOrder(OrderAnnotation.class)
class DatabaseResetIT extends AbstractIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @Order(1)
    void insertedRowIsVisibleWithinTest() {
        jdbc.update("insert into git_credential (name, type, username, secret_enc, created_at) "
                + "values (?, ?, ?, ?, ?)",
            "reset-demo", "TOKEN", "demo", "v1:xxx", LocalDateTime.now());

        assertThat(jdbc.queryForObject("select count(*) from git_credential", Integer.class))
            .isEqualTo(1);
    }

    @Test
    @Order(2)
    void rowFromPreviousTestIsGone() {
        assertThat(jdbc.queryForObject("select count(*) from git_credential", Integer.class))
            .isZero();
    }
}
