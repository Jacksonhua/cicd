package com.local.cicd.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class MigrationParityTest {

    // 路径相对 backend/ 工作目录：从别处运行会直接抛 NoSuchFileException，这是有意的响亮失败
    private static final Path ROOT = Path.of("src/main/resources/db/migration");
    private static final Pattern MIGRATION_FILE = Pattern.compile("^V\\d+__.+\\.sql$");
    private static final Pattern CREATE = Pattern.compile(
        "CREATE\\s+TABLE\\s+`?(\\w+)`?\\s*\\((.*?)\\)\\s*(ENGINE|;)", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern COLUMN = Pattern.compile(
        "^\\s*`?(\\w+)`?\\s+[A-Z]", Pattern.MULTILINE);
    private static final Set<String> NOT_COLUMNS = Set.of(
        "PRIMARY", "UNIQUE", "CONSTRAINT", "KEY", "INDEX", "FOREIGN", "CHECK");

    @Test
    void mysqlAndH2MigrationsDefineTheSameTablesAndColumns() throws IOException {
        Map<String, Set<String>> mysql = parse(ROOT.resolve("mysql"));
        Map<String, Set<String>> h2 = parse(ROOT.resolve("h2"));

        // 守卫必须先在"看得见"的前提下才可信：解析不到 = 直接失败，而不是空集合互相相等
        assertThat(mysql.keySet()).containsExactlyInAnyOrder(
            "git_credential", "registry", "project", "project_variable",
            "config_output", "tag_sequence",
            "build", "build_stage", "deploy_record", "webhook_delivery", "settings");
        assertThat(h2.keySet()).isEqualTo(mysql.keySet());

        mysql.forEach((table, columns) -> {
            assertThat(columns).as("表 %s 解析出的列不能为空", table).isNotEmpty();
            assertThat(h2.get(table))
                .as("表 %s 的列必须与 MySQL 版一致", table)
                .isEqualTo(columns);
        });
    }

    private Map<String, Set<String>> parse(Path dir) throws IOException {
        Map<String, Set<String>> schema = new LinkedHashMap<>();
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(p -> MIGRATION_FILE.matcher(p.getFileName().toString()).matches())
                .sorted()
                .forEach(file -> {
                    try {
                        String sql = Files.readString(file, StandardCharsets.UTF_8);
                        Matcher table = CREATE.matcher(sql);
                        while (table.find()) {
                            Set<String> columns = new LinkedHashSet<>();
                            Matcher column = COLUMN.matcher(table.group(2));
                            while (column.find()) {
                                String name = column.group(1).toLowerCase();
                                if (!NOT_COLUMNS.contains(name.toUpperCase())) {
                                    columns.add(name);
                                }
                            }
                            schema.put(table.group(1).toLowerCase(), columns);
                        }
                    } catch (IOException e) {
                        throw new IllegalStateException(e);
                    }
                });
        }
        return schema;
    }
}
