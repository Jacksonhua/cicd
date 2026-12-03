package com.local.cicd.git;

import com.local.cicd.common.ApiException;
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
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * 凭据与 git 工作区：{@code {CICD_HOME}/repos/{slug}.git} 做镜像缓存，
 * 每次构建在 {@code {CICD_HOME}/workspaces/{slug}/{buildNo}} 重新克隆。
 * 所有命令以 argv 执行，不做 shell 拼接；鉴权参数只附加给真正联网的命令。
 */
@Service
public class GitService {

    private static final Duration GIT_TIMEOUT = Duration.ofMinutes(10);
    private static final Duration PUSH_TIMEOUT = Duration.ofMinutes(2);
    private static final List<String> DEFAULT_BRANCHES = List.of("main", "master");
    private static final Pattern HTTP_USERINFO =
        Pattern.compile("^(https?://)[^/@\\s]+@", Pattern.CASE_INSENSITIVE);

    private final CommandRunner runner;
    private final CommandResolver resolver;
    private final PomVersionReader pomVersionReader;
    private final SshKeyStore sshKeys;
    private final Path home;

    public GitService(CommandRunner runner, CommandResolver resolver,
                      PomVersionReader pomVersionReader, CicdProperties properties) {
        this.runner = runner;
        this.resolver = resolver;
        this.pomVersionReader = pomVersionReader;
        this.home = Path.of(properties.home()).toAbsolutePath().normalize();
        this.sshKeys = new SshKeyStore(this.home);
    }

    /**
     * SSH 私钥只在整次拉取期间存在：clone --mirror、fetch 共用同一份临时文件，
     * 方法返回或抛异常时立即删除。本地命令（clone --shared/checkout/rev-parse）不带鉴权参数。
     */
    public CloneResult prepareWorkspace(long buildNo, String slug, String repoUrl,
                                        String ref, String modulePath, GitAuth auth) {
        return sshKeys.withKey(auth,
            key -> cloneWorkspace(buildNo, slug, repoUrl, ref, modulePath, auth, key));
    }

    private CloneResult cloneWorkspace(long buildNo, String slug, String repoUrl,
                                       String ref, String modulePath, GitAuth auth,
                                       SshKeyStore.SshKey key) {
        // slug 会参与目录删除，先用 PathGuard 钉在 home 内；越界统一表现为 GitException
        Path projectWorkspaces = inside(home.resolve("workspaces"), slug,
            "非法的项目标识: " + slug);
        Path mirrorRoot = inside(home.resolve("repos"), slug + ".git",
            "非法的项目标识: " + slug);

        Path mirror = ensureMirror(mirrorRoot, slug, repoUrl, auth, key);

        Path workspace = inside(projectWorkspaces, String.valueOf(buildNo),
            "非法的构建号: " + buildNo);
        // 工作区是一次性的：同号重跑必须从干净目录开始，不能残留上次构建的产物
        deleteRecursively(workspace);
        createDirectories(workspace);

        exec(git(workspace, "clone", "--shared", "--no-checkout",
            mirror.toString(), workspace.toString()), "克隆工作区失败: " + slug);

        // 落盘的 origin URL 不含 userinfo，避免 token 写进 .git/config
        exec(git(workspace, "remote", "set-url", "origin", stripUserInfo(repoUrl)),
            "重设 origin 失败: " + slug);

        checkout(workspace, ref);
        String sha = output(workspace, "rev-parse", "HEAD");
        String subject = output(workspace, "log", "-1", "--pretty=%s");

        Path pom = modulePath == null || modulePath.isBlank()
            ? workspace.resolve("pom.xml")
            : inside(workspace, modulePath,
                "模块路径必须是仓库内的相对路径（例如 backend 或 backend/service）: "
                    + modulePath).resolve("pom.xml");

        return new CloneResult(workspace, sha, subject, pomVersionReader.read(pom));
    }

    public Path identity(Path workspace) {
        return workspace;
    }

    /**
     * 创建注解 tag；同名 tag 已存在时命令失败，转成 {@link GitException}。
     * tagger 身份由 argv 显式给出，不依赖运行主机的 {@code ~/.gitconfig}：
     * 干净的 CI 主机上 {@code git tag -a} 否则会报 unable to auto-detect email address。
     */
    public void createAnnotatedTag(Path workspace, String tag, String message) {
        exec(git(workspace, "-c", "user.name=cicd", "-c", "user.email=cicd@local",
            "-C", workspace.toString(), "tag", "-a", tag, "-m", message),
            "创建 tag 失败: " + tag);
    }

    /**
     * 推送 tag。失败不抛异常，返回 {@link PushStatus#FAILED} 由调用方降级为 WARNING：
     * tag 推送失败不得回滚已产出的镜像或已有 tag。
     */
    public PushStatus pushTag(Path workspace, String tag, GitAuth auth) {
        return pushTagWithDetails(workspace, tag, auth).status();
    }

    /**
     * 推送 tag 并带回失败原因，供 M3 在 WARNING 里展示。
     * 成功时 message 为 null；超时至少给出「命令超时」；其余失败取脱敏输出的最后 20 行，
     * 截断到 2000 字符，避免 M3 拼出以冒号结尾的空警告。
     *
     * <p>凭据准备失败（例如带口令私钥被拒）同样降级为 {@link PushStatus#FAILED}：
     * tag 推送失败不得抛出异常、阻塞构建。
     */
    public TagOutcome pushTagWithDetails(Path workspace, String tag, GitAuth auth) {
        try {
            return sshKeys.withKey(auth, key -> {
                CommandResult result = runner.run(networkGit(workspace, auth, key,
                    "-C", workspace.toString(), "push", "origin", "--", "refs/tags/" + tag),
                    line -> { });
                if (result.success()) {
                    return new TagOutcome(tag, PushStatus.PUSHED, null);
                }
                String detail = tail(result.output(), 20, 2000);
                String message = detail;
                if (result.timedOut()) {
                    message = detail.isBlank() ? "命令超时"
                        : "命令超时" + System.lineSeparator() + detail;
                }
                return new TagOutcome(tag, PushStatus.FAILED, message);
            });
        } catch (GitException e) {
            String detail = e.getMessage() == null || e.getMessage().isBlank()
                ? "凭据准备失败" : e.getMessage();
            return new TagOutcome(tag, PushStatus.FAILED, detail);
        }
    }

    /** 列出工作区本地 tag，按字典序排序。 */
    public List<String> listTags(Path workspace) {
        return output(workspace, "tag", "-l").lines()
            .filter(s -> !s.isBlank())
            .sorted()
            .toList();
    }

    /**
     * 从本地镜像重推已有 tag：工作区已被清理时仍然可用。
     * 显式给仓库 URL 而不是 "origin"——clone --mirror 出来的仓库带 remote.origin.mirror=true，
     * 走 "origin" 会把 push 语义悄悄变成 --mirror。
     */
    public PushStatus repushTag(String slug, String repoUrl, String tag, String commitSha,
                                String message, GitAuth auth) {
        return sshKeys.withKey(auth,
            key -> doRepushTag(slug, repoUrl, tag, commitSha, message, auth, key));
    }

    private PushStatus doRepushTag(String slug, String repoUrl, String tag, String commitSha,
                                   String message, GitAuth auth, SshKeyStore.SshKey key) {
        Path mirror = home.resolve("repos").resolve(slug + ".git");
        if (!Files.isDirectory(mirror)) {
            throw new GitException("本地镜像不存在，无法重推: " + slug);
        }
        if (!tagExists(mirror, tag)) {
            if (commitSha == null || commitSha.isBlank()) {
                throw new GitException("镜像与构建记录里都找不到 tag " + tag + " 对应的提交");
            }
            // 本地建 tag 不联网，不带任何凭据参数
            exec(gitDirSpec(mirror, "tag", "-a", tag, commitSha, "-m", message),
                "在镜像里重建 tag 失败: " + tag);
        }
        CommandResult result = runner.run(
            networkGitDir(mirror, auth, key, "push", repoUrl, "refs/tags/" + tag), line -> { });
        if (result.success()) {
            return PushStatus.PUSHED;
        }
        String detail = result.timedOut() ? "命令超时" : "退出码 " + result.exitCode();
        throw new GitException("推送 tag 失败: " + tag + " (" + detail + ")\n" + result.output());
    }

    private boolean tagExists(Path mirror, String tag) {
        CommandResult result = runner.run(CommandSpec.of(home,
            resolver.git(), "--git-dir", mirror.toString(), "rev-parse", "--verify",
            "refs/tags/" + tag), line -> { });
        return result.success();
    }

    /** git 全局参数顺序：-c 必须在子命令之前；--git-dir 让裸镜像仓库可直接操作。 */
    private CommandSpec gitDirSpec(Path mirror, String... args) {
        return gitDirSpec(mirror, List.of(), args);
    }

    /** 联网的镜像命令（repush 的 push）额外带鉴权参数，其余与 {@link #gitDirSpec} 一致。 */
    private CommandSpec networkGitDir(Path mirror, GitAuth auth, SshKeyStore.SshKey key,
                                      String... args) {
        return gitDirSpec(mirror, networkAuthArgs(auth, key), args);
    }

    private CommandSpec gitDirSpec(Path mirror, List<String> authArgs, String... args) {
        List<String> argv = new ArrayList<>();
        argv.add(resolver.git());
        argv.addAll(authArgs);
        argv.add("-c");
        argv.add("user.name=cicd");
        argv.add("-c");
        argv.add("user.email=cicd@local");
        argv.add("--git-dir");
        argv.add(mirror.toString());
        argv.addAll(List.of(args));
        return new CommandSpec(argv, home, Map.of(), PUSH_TIMEOUT);
    }

    private Path ensureMirror(Path mirror, String slug, String repoUrl, GitAuth auth,
                              SshKeyStore.SshKey key) {
        // 半途失败的镜像目录不可用，只有 HEAD 存在才算可用镜像
        boolean existed = Files.isRegularFile(mirror.resolve("HEAD"));
        if (!existed) {
            // 清掉半成品，否则残留目录会让后续每次构建都在 clone 处失败
            deleteRecursively(mirror);
            createDirectories(mirror.getParent());
            exec(networkGit(home, auth, key, "clone", "--mirror", repoUrl, mirror.toString()),
                "镜像仓库克隆失败: " + slug);
        }
        // 镜像仓库同样不落 userinfo；repoUrl 变更时也靠这一步同步
        exec(git(mirror, "remote", "set-url", "origin", stripUserInfo(repoUrl)),
            "重设镜像 origin 失败: " + slug);
        if (existed) {
            exec(networkGit(mirror, auth, key, "fetch", "--prune", "--tags", "origin"),
                "更新镜像仓库失败: " + slug);
        }
        return mirror;
    }

    /**
     * 显式指定 ref 时只认 {@code origin/{ref}} 与 {@code {ref}}（当作提交），
     * 找不到就失败，绝不静默回落到默认分支；ref 为空才按 main → master 回落。
     */
    private void checkout(Path workspace, String ref) {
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
                exec(git(workspace, "checkout", "--detach", candidate),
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

    /** 联网命令（clone --mirror、fetch、push）才带鉴权参数。 */
    private CommandSpec networkGit(Path workDir, GitAuth auth, SshKeyStore.SshKey key,
                                   String... args) {
        List<String> argv = new ArrayList<>();
        argv.add(resolver.git());
        argv.addAll(networkAuthArgs(auth, key));
        argv.addAll(List.of(args));
        return new CommandSpec(argv, workDir, Map.of(), GIT_TIMEOUT);
    }

    /**
     * 联网命令的凭据参数：HTTPS 走 {@code http.extraHeader}；SSH 只给 key 文件路径，
     * 私钥内容永远不会出现在 argv 里。本地命令不调用这里，因此不会误带凭据。
     */
    private static List<String> networkAuthArgs(GitAuth auth, SshKeyStore.SshKey key) {
        List<String> args = new ArrayList<>(authArgs(auth));
        if (key != null && key.present()) {
            args.add("-c");
            args.add("core.sshCommand=" + sshCommand(key.privateKey(), key.knownHosts()));
        }
        return args;
    }

    /**
     * {@code core.sshCommand} 由 git 交给 shell 执行，路径可能含空格，必须用 POSIX
     * 单引号包裹（内部单引号替换为 {@code '\''}）。known_hosts 用 TOFU：首次连接
     * 记录 host key，之后按记录校验（OpenSSH 7.6+ 的 accept-new）。
     */
    static String sshCommand(Path privateKey, Path knownHosts) {
        return "ssh -i " + shellQuote(privateKey.toString())
            + " -o IdentitiesOnly=yes"
            + " -o StrictHostKeyChecking=accept-new"
            + " -o UserKnownHostsFile=" + shellQuote(knownHosts.toString());
    }

    static String shellQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    /** 本地命令（clone --shared、checkout、rev-parse…），不带鉴权参数。 */
    private CommandSpec git(Path workDir, String... args) {
        List<String> argv = new ArrayList<>();
        argv.add(resolver.git());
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

    /**
     * 只对 http(s) URL 剥掉 userinfo：token 只会出现在这里。
     * {@code ssh://git@host}、{@code git@host:path}、{@code file://} 原样返回，
     * 否则会连 SSH 用户名一起丢掉，导致下次 fetch 才认证失败。
     */
    static String stripUserInfo(String url) {
        if (url == null) {
            return null;
        }
        return HTTP_USERINFO.matcher(url).replaceAll("$1");
    }

    private CommandResult exec(CommandSpec spec, String failureMessage) {
        CommandResult result = runner.run(spec, line -> { });
        if (!result.success()) {
            String detail = result.timedOut() ? "命令超时" : "退出码 " + result.exitCode();
            // describe() 与 maskText 双重脱敏：git 输出可能原样回显带 token 的远端 URL
            throw new GitException(failureMessage + " (" + detail + "): " + spec.describe()
                + "\n" + CommandSpec.maskText(result.output()));
        }
        return result;
    }

    private String output(Path workDir, String... args) {
        CommandResult result = exec(git(workDir, args), "git " + args[0] + " 失败: " + workDir);
        return result.output().trim();
    }

    /** 取脱敏输出的末尾若干行并压到 maxChars 内；message 会进构建日志，绝不回显 token。 */
    private static String tail(String output, int maxLines, int maxChars) {
        List<String> lines = CommandSpec.maskText(output == null ? "" : output).lines()
            .filter(line -> !line.isBlank())
            .toList();
        String joined = String.join(System.lineSeparator(),
            lines.subList(Math.max(0, lines.size() - maxLines), lines.size()));
        return joined.length() <= maxChars ? joined : joined.substring(joined.length() - maxChars);
    }

    private static Path inside(Path base, String relative, String message) {
        try {
            return PathGuard.resolveInside(base, relative);
        } catch (ApiException e) {
            throw new GitException(message, e);
        }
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
