package com.local.cicd.docker;

import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandRunner;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.exec.OutputSink;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.stereotype.Service;

@Service
public class DockerService {

    static final Duration PROBE_TIMEOUT = Duration.ofSeconds(15);
    static final Duration BUILD_TIMEOUT = Duration.ofMinutes(20);
    static final Duration PUSH_TIMEOUT = Duration.ofMinutes(20);
    static final Duration LOGIN_TIMEOUT = Duration.ofMinutes(2);

    private final CommandRunner runner;
    private final CommandResolver resolver;

    public DockerService(CommandRunner runner, CommandResolver resolver) {
        this.runner = runner;
        this.resolver = resolver;
    }

    /**
     * 探活：必须查 Server 版本。daemon 未启动时 docker 立即非零退出，
     * 不会拖到构建超时；`docker --version` 在这种情况下仍返回 0，故不采用。
     */
    public void version(Path workDir) {
        CommandResult result = runner.run(
            CommandSpec.of(workDir, resolver.docker(), "version", "--format", "{{.Server.Version}}")
                .withTimeout(PROBE_TIMEOUT),
            line -> { });

        if (!result.success()) {
            String reason = result.timedOut()
                ? "docker version 超时 " + PROBE_TIMEOUT.toSeconds() + "s"
                : "docker version 退出码 " + result.exitCode();
            String detail = DockerException.tail(result.output(), 20);
            throw new DockerException(
                "Docker daemon 不可用（" + reason + "）：请确认 docker 服务已启动，"
                    + "且当前用户有访问权限（Linux 下通常需要加入 docker 组）"
                    + (detail.isEmpty() ? "" : "\n" + detail),
                result.timedOut(), result.exitCode(), result.output());
        }
    }

    /** 工作区即构建上下文，`-f` 指向物化后的 Dockerfile。 */
    public void build(Path contextDir, String dockerfile, String imageRef, OutputSink sink) {
        CommandResult result = runner.run(
            CommandSpec.of(contextDir, resolver.docker(),
                    "build", "-t", imageRef, "-f", dockerfile, ".")
                .withTimeout(BUILD_TIMEOUT),
            sink);

        if (!result.success()) {
            throw DockerException.of("docker build " + imageRef, result, BUILD_TIMEOUT);
        }
    }

    /** 密码只经 stdin；argv 里只有用户名。 */
    public void login(String host, String username, String password, OutputSink sink) {
        if (password == null || password.isEmpty()) {
            throw new DockerException("registry 密码为空，无法登录 " + host, false, -1, "");
        }
        CommandResult result = runner.run(
            CommandSpec.of(Path.of("."), resolver.docker(),
                    "login", host, "-u", username, "--password-stdin")
                .withTimeout(LOGIN_TIMEOUT)
                .withStdin(password),
            sink);

        if (!result.success()) {
            throw DockerException.of("docker login " + host, result, LOGIN_TIMEOUT);
        }
    }

    public void push(String imageRef, OutputSink sink) {
        CommandResult result = runner.run(
            CommandSpec.of(Path.of("."), resolver.docker(), "push", imageRef)
                .withTimeout(PUSH_TIMEOUT),
            sink);

        if (!result.success()) {
            throw DockerException.of("docker push " + imageRef, result, PUSH_TIMEOUT);
        }
    }
}
