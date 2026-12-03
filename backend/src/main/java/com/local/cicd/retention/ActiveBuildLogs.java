package com.local.cicd.retention;

import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 正在写入的构建日志：清理时必须放过，否则 SSE 会读到已被删除的 inode。 */
public interface ActiveBuildLogs {
    Set<Path> paths();
}

@Component
class JdbcActiveBuildLogs implements ActiveBuildLogs {

    private static final String SQL = """
        SELECT log_path FROM build
        WHERE status IN ('QUEUED', 'RUNNING') AND log_path IS NOT NULL
        """;

    private final JdbcTemplate jdbc;

    JdbcActiveBuildLogs(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<Path> paths() {
        return jdbc.queryForList(SQL, String.class).stream()
            .map(value -> Path.of(value).toAbsolutePath().normalize())
            .collect(Collectors.toUnmodifiableSet());
    }
}
