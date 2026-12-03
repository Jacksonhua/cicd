package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractWebIntegrationTest;
import com.local.cicd.support.TestAwait;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.function.Predicate;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class BuildStreamControllerIT extends AbstractWebIntegrationTest {

    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    @Autowired
    BuildService buildService;

    @Autowired
    ProjectService projectService;

    private long project(String slug) {
        return projectService.create(new ProjectRequest(slug,
            "https://example.com/" + slug + ".git", null, "main", null, null, null,
            false, null, null, null, null, null, null, null, null, false, null)).getId();
    }

    private long build(long projectId) {
        return buildService.create(projectId, BuildRequest.empty()).getId();
    }

    private void attachLog(long buildId, String content) throws IOException {
        Path log = Files.createTempFile("sse", ".log");
        Files.writeString(log, content, StandardCharsets.UTF_8);
        buildService.attachLog(buildId, log);
    }

    private HttpRequest streamRequest(long buildId, long offset) {
        return HttpRequest.newBuilder(URI.create(
                "http://localhost:" + port + "/api/builds/" + buildId + "/stream?offset=" + offset))
            .GET()
            .build();
    }

    /** 读流直到 predicate 满足，返回已收集的原始 SSE 文本，最后关闭连接。 */
    private String readUntil(long buildId, long offset, Duration timeout,
                             Predicate<String> until) throws Exception {
        HttpResponse<InputStream> response =
            CLIENT.send(streamRequest(buildId, offset), HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);

        StringBuffer body = new StringBuffer();
        InputStream in = response.body();
        Thread reader = new Thread(() -> {
            byte[] buf = new byte[4096];
            int n;
            try {
                while ((n = in.read(buf)) >= 0) {
                    body.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                }
            } catch (IOException ignored) {
                // 连接被测试关闭
            }
        }, "sse-reader");
        reader.setDaemon(true);
        reader.start();

        try {
            TestAwait.until(timeout, () -> until.test(body.toString()));
            return body.toString();
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
                // 已经关闭
            }
        }
    }

    /** 读流直到连接被服务端关闭且已收到 status 帧，返回完整 SSE 文本。 */
    private String readToEof(long buildId, long offset, Duration timeout) throws Exception {
        HttpResponse<InputStream> response =
            CLIENT.send(streamRequest(buildId, offset), HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);

        StringBuffer body = new StringBuffer();
        AtomicBoolean eof = new AtomicBoolean(false);
        InputStream in = response.body();
        Thread reader = new Thread(() -> {
            try (in) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    body.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                }
                eof.set(true);
            } catch (IOException ignored) {
                // 读取被中断
            }
        }, "sse-reader-eof");
        reader.setDaemon(true);
        reader.start();

        TestAwait.until(timeout, () -> eof.get() && body.toString().contains("event:status"));
        return body.toString();
    }

    @Test
    void streamSendsOnlyCompleteLinesAfterOffset() throws Exception {
        long buildId = build(project("svc-stream-lines"));
        buildService.startRunning(buildId);
        // "alpha\n" 占 6 字节；beta 之后是完整行，gamma-pending 是尾随半行（无换行）
        attachLog(buildId, "alpha\nbeta\ngamma-pending");

        String body = readUntil(buildId, 6, Duration.ofSeconds(10),
            text -> text.contains("\"lines\":[\"beta\"]"));

        assertThat(body).contains("event:log");
        assertThat(body).contains("\"lines\":[\"beta\"]");
        assertThat(body).doesNotContain("gamma-pending");
    }

    @Test
    void terminalBuildSendsStatusFrameThenCloses() throws Exception {
        long buildId = build(project("svc-stream-terminal"));
        buildService.startRunning(buildId);
        attachLog(buildId, "done\n");
        buildService.completeBuild(buildId, BuildStatus.SUCCESS, null, null);

        String body = readToEof(buildId, 0, Duration.ofSeconds(10));

        assertThat(body).contains("event:log", "event:stage", "event:status");
        assertThat(body).contains("\"status\":\"SUCCESS\"");
    }
}
