package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.pipeline.BuildPipeline;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.dto.ProjectRequest;
import com.local.cicd.support.AbstractIntegrationTest;
import com.local.cicd.support.TestAwait;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

@SpringBootTest(properties = {
    "cicd.dispatch.enabled=true",
    // 独立数据库名：本类启用 dispatch 后会有 daemon worker 线程在测试类结束后仍可能写库，
    // 与其它测试类共享 jdbc:h2:mem:cicd 会造成偶发串扰。用独立库彻底隔离。
    "spring.datasource.url=jdbc:h2:mem:cicd_dispatch;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1"
})
@Import(BuildDispatcherIT.FakePipelineConfig.class)
class BuildDispatcherIT extends AbstractIntegrationTest {

    @Autowired
    BuildDispatcher dispatcher;

    @Autowired
    BuildService buildService;

    @Autowired
    ProjectService projectService;

    @Autowired
    FakePipeline pipeline;

    private long project(String name) {
        return projectService.create(new ProjectRequest(name,
            "https://example.com/" + name + ".git", null, "main", null, null, null,
            false, null, null, null, null, null, null, null, null, false, null)).getId();
    }

    @Test
    void respectsGlobalConcurrencyLimitAndProjectMutex() {
        long a = project("disp-a");
        long b = project("disp-b");
        long c = project("disp-c");
        List<Long> ids = List.of(
            buildService.create(a, BuildRequest.empty()).getId(),
            buildService.create(a, BuildRequest.empty()).getId(),
            buildService.create(b, BuildRequest.empty()).getId(),
            buildService.create(c, BuildRequest.empty()).getId());

        ids.forEach(dispatcher::enqueue);
        TestAwait.until(Duration.ofSeconds(30), () -> pipeline.executed.size() == 4);

        assertThat(pipeline.maxGlobal.get()).isLessThanOrEqualTo(2);
        assertThat(pipeline.maxPerProject.get()).isEqualTo(1);
        assertThat(pipeline.executed).containsExactlyInAnyOrderElementsOf(ids);
    }

    @Test
    void recoveryInterruptsRunningAndRunsRequeuedBuild() {
        long runningProject = project("disp-rec-a");
        long queuedProject = project("disp-rec-b");
        Build running = buildService.create(runningProject, BuildRequest.empty());
        buildService.startRunning(running.getId());
        buildService.startStage(running.getId(), StageType.CLONE);
        Build queued = buildService.create(queuedProject, BuildRequest.empty());

        dispatcher.recover();

        assertThat(buildService.get(running.getId()).getStatus()).isEqualTo(BuildStatus.INTERRUPTED);
        TestAwait.until(Duration.ofSeconds(20), () -> pipeline.executed.contains(queued.getId()));
    }

    @TestConfiguration
    static class FakePipelineConfig {

        @Bean
        @Primary
        FakePipeline fakePipeline(BuildRepository builds) {
            return new FakePipeline(builds);
        }
    }

    static class FakePipeline implements BuildPipeline {

        private final BuildRepository builds;
        private final AtomicInteger running = new AtomicInteger();
        final AtomicInteger maxGlobal = new AtomicInteger();
        final AtomicInteger maxPerProject = new AtomicInteger();
        final Map<Long, AtomicInteger> projectRunning = new ConcurrentHashMap<>();
        final Set<Long> executed = ConcurrentHashMap.newKeySet();

        FakePipeline(BuildRepository builds) {
            this.builds = builds;
        }

        @Override
        public void run(long buildId) {
            long projectId = builds.findById(buildId).orElseThrow().getProjectId();
            int globalNow = running.incrementAndGet();
            maxGlobal.accumulateAndGet(globalNow, Math::max);
            int projectNow = projectRunning
                .computeIfAbsent(projectId, key -> new AtomicInteger()).incrementAndGet();
            maxPerProject.accumulateAndGet(projectNow, Math::max);
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                projectRunning.get(projectId).decrementAndGet();
                running.decrementAndGet();
            }
            builds.findById(buildId).ifPresent(build -> {
                build.setStatus(BuildStatus.SUCCESS);
                builds.save(build);
            });
            executed.add(buildId);
        }
    }
}
