package com.local.cicd.pipeline.stage;

import com.local.cicd.build.BuildCancelRegistry;
import com.local.cicd.build.StageType;
import com.local.cicd.exec.CommandLineTokenizer;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandRunner;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.exec.ShellCommand;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.Stage;
import com.local.cicd.pipeline.StageException;
import com.local.cicd.pipeline.StageResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class MavenBuildStage implements Stage {

    static final Duration BUILD_TIMEOUT = Duration.ofMinutes(30);

    private final CommandRunner commandRunner;
    private final CommandResolver commandResolver;
    private final JarResolver jarResolver;
    private final TagAllocator tagAllocator;

    public MavenBuildStage(CommandRunner commandRunner,
                           CommandResolver commandResolver,
                           JarResolver jarResolver,
                           TagAllocator tagAllocator) {
        this.commandRunner = commandRunner;
        this.commandResolver = commandResolver;
        this.jarResolver = jarResolver;
        this.tagAllocator = tagAllocator;
    }

    @Override
    public StageType type() {
        return StageType.BUILD;
    }

    @Override
    public StageResult run(BuildContext ctx) {
        CommandSpec spec = commandSpec(ctx);
        ctx.getLog().line("执行: " + String.join(" ", spec.argv()));

        CommandResult result = commandRunner.run(
            BuildCancelRegistry.runKey(ctx.getBuildId()),
            spec,
            line -> ctx.getLog().line(line));

        ctx.getAttributes().put("exitCode", String.valueOf(result.exitCode()));

        if (result.timedOut()) {
            throw new StageException("TIMEOUT after " + BUILD_TIMEOUT.toMinutes() + "m");
        }
        if (!result.success()) {
            throw new StageException("mvn 退出码 " + result.exitCode());
        }

        String jarPath = jarResolver.resolve(ctx.getWorkspace(),
            ctx.getSettings().modulePath(), ctx.getSettings().jarGlob());
        ctx.setJarPath(jarPath);
        ctx.getLog().line("构建产物: " + jarPath);

        // 版本号必须在这里分配：镜像 tag 与 git tag 必须相同，
        // 而 IMAGE 在 TAG 之前执行，所以不能在 TAG 阶段才生成。
        String tag = tagAllocator.allocate(ctx);
        ctx.setTag(tag);
        return StageResult.ok("产物 " + jarPath + "，版本 " + tag);
    }

    CommandSpec commandSpec(BuildContext ctx) {
        String custom = ctx.getProject().getBuildCommand();
        if (custom != null && !custom.isBlank()) {
            return new CommandSpec(ShellCommand.argv(custom), ctx.getWorkspace(),
                Map.of("MAVEN_OPTS", "-Dfile.encoding=UTF-8"), BUILD_TIMEOUT);
        }
        List<String> tokens = CommandLineTokenizer.split(ctx.getSettings().buildCommand());
        List<String> argv = new ArrayList<>();
        argv.add(commandResolver.mvn());
        if (tokens.size() > 1) {
            argv.addAll(tokens.subList(1, tokens.size()));
        } else {
            argv.addAll(List.of("-B", "-DskipTests", "-Dfile.encoding=UTF-8", "clean", "package"));
        }
        return new CommandSpec(argv, ctx.getWorkspace(),
            Map.of("MAVEN_OPTS", "-Dfile.encoding=UTF-8"), BUILD_TIMEOUT);
    }
}
