package com.local.cicd.support;

import java.time.LocalDateTime;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 往 build 表插一条最小记录，只为满足 deploy_record 的外键与重部署读 image_ref。
 * 若 M3 的 build 表还有其它 NOT NULL 列，在这里补默认值——不要改业务代码，也不要改表。
 */
public final class BuildFixture {

    private BuildFixture() {
    }

    public static long insert(JdbcTemplate jdbc, long projectId, long buildNo, String imageRef) {
        jdbc.update("""
            insert into build (project_id, build_no, status, trigger_type, trigger_by, branch,
                               commit_sha, commit_message, pom_version, tag_name, image_ref,
                               log_path, started_at)
            values (?, ?, 'SUCCESS', 'MANUAL', 'test', 'main', ?, 'test commit', '1.0.0', ?, ?, ?, ?)
            """,
            projectId,
            buildNo,
            "0".repeat(40),
            "v1.0.0-000101-" + String.format("%02d", buildNo),
            imageRef,
            "/tmp/cicd-test/build-" + buildNo + ".log",
            LocalDateTime.now());
        return jdbc.queryForObject(
            "select id from build where project_id = ? and build_no = ?",
            Long.class, projectId, buildNo);
    }
}
