package com.local.cicd.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class SchemaSmokeIT extends AbstractIntegrationTest {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void createsAllConfigTables() {
        List<String> tables = jdbc.queryForList(
                "select table_name from information_schema.tables where table_schema = 'public'",
                String.class)
            .stream().map(String::toLowerCase).sorted().toList();

        assertThat(tables).contains(
            "config_output", "git_credential", "project", "project_variable",
            "registry", "tag_sequence", "flyway_schema_history");
    }
}
