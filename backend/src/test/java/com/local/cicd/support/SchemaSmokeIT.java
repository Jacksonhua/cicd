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
    void createsAllTables() {
        List<String> tables = tableNames();

        assertThat(tables).contains(
            "config_output", "git_credential", "project", "project_variable",
            "registry", "tag_sequence", "flyway_schema_history",
            "build", "build_stage", "deploy_record", "webhook_delivery", "settings");
    }

    @Test
    void buildTableHasUniquenessConstraints() {
        // H2 会把 UNIQUE 约束的索引命名为 `<约束名>_index_<n>`（带后缀），
        // 因此约束名走 table_constraints（名字精确），普通索引 idx_build_status 走 indexes。
        assertThat(uniqueConstraintNames("build"))
            .contains("uk_build_project_no", "uk_build_project_tag");
        assertThat(indexNames("build")).contains("idx_build_status");
        assertThat(uniqueConstraintNames("build_stage")).contains("uk_build_stage");
        assertThat(uniqueConstraintNames("webhook_delivery")).contains("uk_webhook_delivery");
    }

    private List<String> tableNames() {
        return jdbc.queryForList(
                "select table_name from information_schema.tables where table_schema = 'public'",
                String.class)
            .stream().map(String::toLowerCase).toList();
    }

    private List<String> uniqueConstraintNames(String table) {
        return jdbc.queryForList(
                "select constraint_name from information_schema.table_constraints "
                    + "where table_schema = 'public' and table_name = ? and constraint_type = 'UNIQUE'",
                String.class, table)
            .stream().map(String::toLowerCase).toList();
    }

    private List<String> indexNames(String table) {
        return jdbc.queryForList(
                "select index_name from information_schema.indexes "
                    + "where table_schema = 'public' and table_name = ?",
                String.class, table)
            .stream().map(String::toLowerCase).toList();
    }
}
