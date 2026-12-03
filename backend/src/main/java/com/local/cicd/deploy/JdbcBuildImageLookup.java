package com.local.cicd.deploy;

import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class JdbcBuildImageLookup implements BuildImageLookup {

    private final JdbcTemplate jdbc;

    public JdbcBuildImageLookup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<BuildImage> find(long buildId) {
        return jdbc.query(
            "select id, project_id, build_no, image_ref from build where id = ?",
            rs -> rs.next()
                ? Optional.of(new BuildImage(
                    rs.getLong("id"),
                    rs.getLong("project_id"),
                    rs.getLong("build_no"),
                    rs.getString("image_ref")))
                : Optional.empty(),
            buildId);
    }
}
