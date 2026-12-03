package com.local.cicd.webhook;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 只读查询，不扩展 M3 的 BuildRepository：M6 不拥有 build 表，也不想和 M3 的接口定义打架。
 * 若 M3 的列名不同，只改这一条 SQL。
 */
@Component
public class SuccessfulBuildLookup {

    private static final String SQL = """
        SELECT COUNT(*) FROM build
        WHERE project_id = ? AND commit_sha = ? AND status = 'SUCCESS'
        """;

    private final JdbcTemplate jdbc;

    public SuccessfulBuildLookup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean existsFor(long projectId, String commitSha) {
        if (commitSha == null) {
            return false;
        }
        Integer count = jdbc.queryForObject(SQL, Integer.class, projectId, commitSha);
        return count != null && count > 0;
    }
}
