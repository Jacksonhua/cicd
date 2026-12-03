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
import java.nio.file.Files;
import java.nio.file.Path;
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

        Path workDir = ctx.getWorkspace();
        if (buildsInsideModule(ctx)) {
            String module = ctx.getSettings().modulePath().trim();
            argv = withoutModuleFlags(argv);
            workDir = ctx.getWorkspace().toAbsolutePath().normalize().resolve(module).normalize();
            ctx.getLog().line("仓库根没有 pom.xml，改为在 " + module + "/ 内执行 mvn");
        }
        return new CommandSpec(argv, workDir,
            Map.of("MAVEN_OPTS", "-Dfile.encoding=UTF-8"), BUILD_TIMEOUT);
    }

    /**
     * {@code modulePath} 指"项目所在子目录"，而 {@code -pl} 只在仓库根本身是 Maven reactor 时才有意义。
     * 根没有 pom.xml、模块目录里有 pom.xml（常见的 {@code backend/} 布局）→ 直接进模块目录构建，
     * 否则 {@code -pl backend} 会报 "Could not find the selected project in the reactor"。
     */
    private static boolean buildsInsideModule(BuildContext ctx) {
        String module = ctx.getSettings().modulePath();
        if (module == null || module.isBlank()) {
            return false;
        }
        Path root = ctx.getWorkspace().toAbsolutePath().normalize();
        if (Files.isRegularFile(root.resolve("pom.xml"))) {
            return false;
        }
        Path dir = root.resolve(module).normalize();
        return dir.startsWith(root) && Files.isRegularFile(dir.resolve("pom.xml"));
    }

    /** 去掉 {@code -pl <module>} 与 {@code -am}：已经在模块目录里，不需要再选工程。 */
    private static List<String> withoutModuleFlags(List<String> argv) {
        List<String> result = new ArrayList<>(argv.size());
        for (int i = 0; i < argv.size(); i++) {
            String token = argv.get(i);
            if ("-pl".equals(token) || "--projects".equals(token)) {
                i++;
                continue;
            }
            if ("-am".equals(token) || "--also-make".equals(token)) {
                continue;
            }
            result.add(token);
        }
        return result;
    }
}
