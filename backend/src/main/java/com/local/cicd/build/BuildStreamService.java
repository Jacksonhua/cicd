package com.local.cicd.build;

import com.local.cicd.build.dto.StageResponse;
import com.local.cicd.build.log.BuildLogReader;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class BuildStreamService {

    private static final Logger log = LoggerFactory.getLogger(BuildStreamService.class);
    private static final long POLL_INTERVAL_MS = 800;
    private static final long KEEPALIVE_INTERVAL_MS = 15_000;

    private final BuildService buildService;
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "cicd-sse");
        thread.setDaemon(true);
        return thread;
    });

    public BuildStreamService(BuildService buildService) {
        this.buildService = buildService;
    }

    public SseEmitter open(long buildId, long offset) {
        buildService.get(buildId);

        SseEmitter emitter = new SseEmitter(0L);
        Session session = new Session(buildId, offset);
        ScheduledFuture<?> future = scheduler.scheduleWithFixedDelay(
            () -> tick(emitter, session), 0, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);

        Runnable stop = () -> {
            session.closed = true;
            future.cancel(false);
        };
        emitter.onCompletion(stop);
        emitter.onTimeout(stop);
        emitter.onError(error -> stop.run());
        return emitter;
    }

    private void tick(SseEmitter emitter, Session session) {
        if (session.closed) {
            return;
        }
        try {
            Build build = buildService.get(session.buildId);

            if (build.getLogPath() != null) {
                BuildLogReader.Tail tail = BuildLogReader.read(Path.of(build.getLogPath()),
                    session.offset);
                if (!tail.lines().isEmpty()) {
                    session.offset = tail.offset();
                    emitter.send(SseEmitter.event().name("log")
                        .data(new LogEvent(tail.offset(), tail.lines())));
                    session.lastWrite = System.currentTimeMillis();
                }
            }

            List<StageResponse> stages = buildService.stageResponses(session.buildId);
            Set<String> current = new HashSet<>();
            for (StageResponse stage : stages) {
                String signature = stage.stage() + ":" + stage.status() + ":"
                    + (stage.message() == null ? "" : stage.message());
                current.add(signature);
                if (!session.emitted.contains(signature)) {
                    emitter.send(SseEmitter.event().name("stage")
                        .data(new StageEvent(stage.stage().name(), stage.status().name(),
                            stage.message())));
                }
            }
            session.emitted = current;

            if (build.getStatus().terminal()) {
                emitter.send(SseEmitter.event().name("status")
                    .data(new StatusEvent(build.getStatus().name())));
                session.closed = true;
                emitter.complete();
                return;
            }

            long now = System.currentTimeMillis();
            if (now - session.lastWrite >= KEEPALIVE_INTERVAL_MS) {
                emitter.send(SseEmitter.event().comment("keep-alive"));
                session.lastWrite = now;
            }
        } catch (Exception e) {
            session.closed = true;
            log.debug("SSE 连接结束: build={}", session.buildId, e);
            try {
                emitter.completeWithError(e);
            } catch (Exception ignored) {
                // 连接已经关闭
            }
        }
    }

    public record LogEvent(long offset, List<String> lines) {
    }

    public record StageEvent(String stage, String status, String message) {
    }

    public record StatusEvent(String status) {
    }

    private static final class Session {

        private final long buildId;
        private long offset;
        private volatile boolean closed;
        private long lastWrite = System.currentTimeMillis();
        private Set<String> emitted = Set.of();

        private Session(long buildId, long offset) {
            this.buildId = buildId;
            this.offset = Math.max(0, offset);
        }
    }
}
