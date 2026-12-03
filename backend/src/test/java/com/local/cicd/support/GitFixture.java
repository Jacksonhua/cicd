package com.local.cicd.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class GitFixture implements AutoCloseable {

    public final Path root;
    public final Path remote;
    public final Path seed;

    private GitFixture(Path root) {
        this.root = root;
        this.remote = root.resolve("remote.git");
        this.seed = root.resolve("seed");
    }

    public static GitFixture create(String pomVersion) throws IOException, InterruptedException {
        return create(pomVersion, "main");
    }

    /** 只有指定分支的仓库，用来验证 main → master 的回落。 */
    public static GitFixture create(String pomVersion, String branch)
            throws IOException, InterruptedException {
        GitFixture fixture = new GitFixture(Files.createTempDirectory("cicd-git-"));
        fixture.exec(fixture.root, "git", "init", "--bare", fixture.remote.toString());
        fixture.exec(fixture.root, "git", "init", fixture.seed.toString());
        fixture.exec(fixture.seed, "git", "symbolic-ref", "HEAD", "refs/heads/" + branch);
        Files.writeString(fixture.seed.resolve("pom.xml"), """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>com.local</groupId>
              <artifactId>fixture</artifactId>
              <version>%s</version>
            </project>
            """.formatted(pomVersion), StandardCharsets.UTF_8);
        fixture.exec(fixture.seed, "git", "add", ".");
        fixture.exec(fixture.seed, "git", "-c", "user.name=fixture",
            "-c", "user.email=fixture@local", "commit", "-m", "init fixture");
        fixture.exec(fixture.seed, "git", "remote", "add", "origin", fixture.remote.toString());
        fixture.exec(fixture.seed, "git", "push", "-u", "origin", branch);
        return fixture;
    }

    public String headSha() throws IOException, InterruptedException {
        return exec(seed, "git", "rev-parse", "HEAD").trim();
    }

    /** 追加一个提交并推送，返回新提交的 sha。 */
    public String commitFile(String name, String content)
            throws IOException, InterruptedException {
        Files.writeString(seed.resolve(name), content, StandardCharsets.UTF_8);
        exec(seed, "git", "add", ".");
        exec(seed, "git", "-c", "user.name=fixture", "-c", "user.email=fixture@local",
            "commit", "-m", "fixture: " + name);
        exec(seed, "git", "push");
        return exec(seed, "git", "rev-parse", "HEAD").trim();
    }

    /** 供测试在 seed 仓库里追加提交，避免每个用例自己拼 ProcessBuilder。 */
    public String exec(Path workDir, String... argv) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(List.of(argv));
        builder.directory(workDir.toFile());
        builder.redirectErrorStream(true);
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = process.waitFor();
        if (code != 0) {
            throw new IllegalStateException("git 失败(" + code + "): " + String.join(" ", argv)
                + "\n" + output);
        }
        return output;
    }

    @Override
    public void close() throws IOException {
        try (var paths = Files.walk(root)) {
            paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 临时目录清理失败不影响测试结论
                }
            });
        }
    }
}
