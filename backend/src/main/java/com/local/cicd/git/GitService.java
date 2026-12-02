package com.local.cicd.git;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.common.PathGuard;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.CommandResult;
import com.local.cicd.exec.CommandRunner;
import com.local.cicd.exec.CommandSpec;
import com.local.cicd.registry.CredentialType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 凭据与 git 工作区：{@code {CICD_HOME}/repos/{slug}.git} 做镜像缓存，
 * 每次构建在 {@code {CICD_HOME}/workspaces/{slug}/{buildNo}} 重新克隆。
 * 所有命令以 argv 执行，不做 shell 拼接。
 */
@Service
public class GitService {

    private static final Duration GIT_TIMEOUT = Duration.ofMinutes(10);
    private static final List<String> DEFAULT_BRANCHES = List.of("main", "master");

    private final CommandRunner runner;
    private final CommandResolver resolver;
    private final PomVersionReader pomVersionReader;
    private final Path home;

    public GitService(CommandRunner runner, CommandResolver resolver,
                      PomVersionReader pomVersionReader, CicdProperties properties) {
        this.runner = runner;
        this.resolver = resolver;
        this.pomVersionReader = pomVersionReader;
        this.home = Path.of(properties.home()).toAbsolutePath().normalize();
    }

    public CloneResult prepareWorkspace(long buildNo, String slug, String repoUrl,
                                        String ref, String modulePath, GitAuth auth) {
        Path mirror = ensureMirror(slug, repoUrl, auth);

        Path workspace = PathGuard.resolveInside(
            home.resolve("workspaces").resolve(slug), String.valueOf(buildNo));
        // 工作区是一次性的：同号重跑必须从干净目录开始，不能残留上次构建的产物
        deleteRecursively(workspace);
        createDirectories(workspace);

        exec(git(workspace, auth, "clone", "--shared", "--no-checkout",
            mirror.toString(), workspace.toString()), "克隆工作区失败: " + slug);

        exec(git(workspace, auth, "remote", "set-url", "origin", repoUrl),
            "重设 origin 失败: " + slug);

        checkout(workspace, auth, ref);
        String sha = output(workspace, auth, "rev-parse", "HEAD");
        String subject = output(workspace, auth, "log", "-1", "--pretty=%s");

        Path pom = modulePath == null || modulePath.isBlank()
            ? workspace.resolve("pom.xml")
            : PathGuard.resolveInside(workspace, modulePath).resolve("pom.xml");

        return new CloneResult(workspace, sha, subject, pomVersionReader.read(pom));
    }

    public Path identity(Path workspace) {
        return workspace;
    }

    private Path ensureMirror(String slug, String repoUrl, GitAuth auth) {
        Path mirror = home.resolve("repos").resolve(slug + ".git");
        if (Files.isDirectory(mirror)) {
            exec(git(mirror, auth, "fetch", "--prune", "--tags", "origin"),
                "更新镜像仓库失败: " + slug);
            return mirror;
        }
        createDirectories(mirror.getParent());
        exec(git(home, auth, "clone", "--mirror", repoUrl, mirror.toString()),
            "镜像仓库克隆失败: " + slug);
        return mirror;
    }

    /**
     * 显式指定 ref 时只认 {@code origin/{ref}} 与 {@code {ref}}（当作提交），
     * 找不到就失败，绝不静默回落到默认分支；ref 为空才按 main → master 回落。
     */
    private void checkout(Path workspace, GitAuth auth, String ref) {
        List<String> candidates = new ArrayList<>();
        if (ref != null && !ref.isBlank()) {
            String trimmed = ref.trim();
            candidates.add("origin/" + trimmed);
            candidates.add(trimmed);
        } else {
            DEFAULT_BRANCHES.forEach(branch -> candidates.add("origin/" + branch));
        }

        GitException last = null;
        for (String candidate : candidates) {
            try {
                exec(git(workspace, auth, "checkout", "--detach", candidate),
                    "checkout 失败: " + candidate);
                return;
            } catch (GitException e) {
                last = e;
            }
        }
        String message = ref == null || ref.isBlank()
            ? "找不到默认分支（依次尝试 " + DEFAULT_BRANCHES + "）"
            : "找不到分支或提交: " + ref.trim();
        throw new GitException(message + "，尝试过: " + candidates, last);
    }

    private CommandSpec git(Path workDir, GitAuth auth, String... args) {
        List<String> argv = new ArrayList<>();
        argv.add(resolver.git());
        argv.addAll(authArgs(auth));
        argv.addAll(List.of(args));
        return new CommandSpec(argv, workDir, Map.of(), GIT_TIMEOUT);
    }

    static List<String> authArgs(GitAuth auth) {
        if (auth == null || !auth.present() || auth.type() != CredentialType.HTTPS_TOKEN) {
            return List.of();
        }
        String user = auth.username() == null || auth.username().isBlank()
            ? "git" : auth.username();
        String token = Base64.getEncoder()
            .encodeToString((user + ":" + auth.secret()).getBytes(StandardCharsets.UTF_8));
        return List.of("-c", "http.extraHeader=Authorization: Basic " + token);
    }

    private CommandResult exec(CommandSpec spec, String failureMessage) {
        CommandResult result = runner.run(spec, line -> { });
        if (!result.success()) {
            String detail = result.timedOut() ? "命令超时" : "退出码 " + result.exitCode();
            // describe() 已对 http.extraHeader 与 URL userinfo 打码，异常里只放脱敏后的命令
            throw new GitException(failureMessage + " (" + detail + "): " + spec.describe()
                + "\n" + result.output());
        }
        return result;
    }

    private String output(Path workDir, GitAuth auth, String... args) {
        CommandResult result = exec(git(workDir, auth, args), "git " + args[0] + " 失败: " + workDir);
        return result.output().trim();
    }

    private static void deleteRecursively(Path path) {
        if (!Files.exists(path)) {
            return;
        }
        try (var paths = Files.walk(path)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    throw new GitException("清理工作区失败: " + p, e);
                }
            });
        } catch (IOException e) {
            throw new GitException("清理工作区失败: " + path, e);
        }
    }

    private static void createDirectories(Path path) {
        try {
            Files.createDirectories(path);
        } catch (IOException e) {
            throw new GitException("创建目录失败: " + path, e);
        }
    }
}
