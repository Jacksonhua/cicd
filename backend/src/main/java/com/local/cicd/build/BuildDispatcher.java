package com.local.cicd.build;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.pipeline.BuildPipeline;
import java.util.ArrayList;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * 调度器：全局最多 maxConcurrentBuilds 个 RUNNING，同一项目同时只允许一个。
 * 队列本身存在数据库（status=QUEUED），这里的内存队列只是「待唤醒集合」。
 */
@Service
public class BuildDispatcher {

    private static final Logger log = LoggerFactory.getLogger(BuildDispatcher.class);

    private final BuildRepository builds;
    private final BuildService buildService;
    private final BuildPipeline pipeline;
    private final Semaphore permits;
    private final ExecutorService workers;
    private final Set<Long> activeProjects = ConcurrentHashMap.newKeySet();
    private final Queue<Long> pending = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean draining = new AtomicBoolean();
    private final AtomicBoolean rerun = new AtomicBoolean();
    private final boolean enabled;

    public BuildDispatcher(CicdProperties properties,
                           BuildRepository builds,
                           BuildService buildService,
                           BuildPipeline pipeline,
                           @Value("${cicd.dispatch.enabled:true}") boolean enabled) {
        this.builds = builds;
        this.buildService = buildService;
        this.pipeline = pipeline;
        this.enabled = enabled;
        int concurrency = properties.maxConcurrentBuildsOrDefault();
        this.permits = new Semaphore(concurrency);
        this.workers = Executors.newFixedThreadPool(concurrency, runnable -> {
            Thread thread = new Thread(runnable, "cicd-build-worker");
            thread.setDaemon(true);
            return thread;
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        // 关闭调度时连启动恢复也不做：否则「关掉 dispatch」仍会改数据库里的构建状态。
        if (!enabled) {
            log.info("分发已关闭（cicd.dispatch.enabled=false），跳过启动恢复");
            return;
        }
        recover();
    }

    public void recover() {
        BuildService.RecoveryResult result = buildService.recover();
        pending.addAll(result.queued());
        log.info("启动恢复：{} 个构建置 INTERRUPTED，{} 个重新入队",
            result.interrupted(), result.queued().size());
        signal();
    }

    public void enqueue(long buildId) {
        pending.add(buildId);
        signal();
    }

    public int pendingCount() {
        return pending.size();
    }

    /**
     * 唤醒入口：先置 rerun 再尝试拿锁。这样「正在 drain 的线程刚检查完 rerun、准备退出」
     * 与「新任务入队」之间不会丢唤醒——两者至少有一方会看到对方的状态。
     */
    private void signal() {
        rerun.set(true);
        drain();
    }

    private void drain() {
        if (!enabled) {
            return;
        }
        if (!draining.compareAndSet(false, true)) {
            return;
        }
        try {
            // 本轮工作可能在处理期间又有新入队/新释放的并发位，rerun 为真就再跑一轮。
            while (rerun.compareAndSet(true, false)) {
                drainOnce();
            }
        } finally {
            draining.set(false);
        }
        // 退出后再复查一次：覆盖「signal 写在 draining=false 之前、但 drain 已走完」的交错。
        if (rerun.get()) {
            drain();
        }
    }

    private void drainOnce() {
        boolean progressed = true;
        while (progressed) {
            progressed = false;
            for (Long buildId : new ArrayList<>(pending)) {
                Build build = builds.findById(buildId).orElse(null);
                if (build == null || build.getStatus() != BuildStatus.QUEUED) {
                    pending.remove(buildId);
                    continue;
                }
                long projectId = build.getProjectId();
                if (activeProjects.contains(projectId)) {
                    continue;
                }
                if (!permits.tryAcquire()) {
                    continue;
                }
                if (!activeProjects.add(projectId)) {
                    permits.release();
                    continue;
                }
                if (!pending.remove(buildId)) {
                    activeProjects.remove(projectId);
                    permits.release();
                    continue;
                }
                progressed = true;
                workers.submit(() -> execute(buildId, projectId));
            }
        }
    }

    private void execute(long buildId, long projectId) {
        try {
            pipeline.run(buildId);
        } catch (Exception e) {
            log.error("构建 {} 执行异常", buildId, e);
            try {
                buildService.completeBuild(buildId, BuildStatus.FAILED, null,
                    "执行器异常: " + e.getMessage());
            } catch (Exception ignored) {
                log.warn("构建 {} 异常收尾失败", buildId, ignored);
            }
        } finally {
            activeProjects.remove(projectId);
            permits.release();
            signal();
        }
    }
}
