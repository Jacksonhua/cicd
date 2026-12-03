package com.local.cicd.exec;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

@Component
public class ProcessCommandRunner implements CommandRunner {

    private static final Set<String> ENV_ALLOWLIST = Set.of(
        "PATH", "PATHEXT", "SystemRoot", "windir", "SystemDrive",
        "TEMP", "TMP", "HOME", "USERPROFILE",
        "JAVA_HOME", "MAVEN_OPTS",
        "DOCKER_HOST", "DOCKER_CONFIG", "LANG", "LC_ALL",
        "SSH_AUTH_SOCK");

    private static final int MAX_CAPTURE_CHARS = 256 * 1024;
    private static final Duration GRACEFUL_KILL_WAIT = Duration.ofSeconds(5);
    private static final Duration POST_KILL_WAIT = Duration.ofSeconds(10);
    private static final Duration READER_JOIN_WAIT = Duration.ofSeconds(10);

    /** runKey → 进程，供 cancel(runKey) 终止整棵进程树。 */
    private final Map<String, Process> running = new ConcurrentHashMap<>();

    @Override
    public CommandResult run(CommandSpec spec, OutputSink sink) {
        return execute(null, spec, sink);
    }

    @Override
    public CommandResult run(String runKey, CommandSpec spec, OutputSink sink) {
        return execute(runKey, spec, sink);
    }

    @Override
    public void cancel(String runKey) {
        if (runKey == null) {
            return;
        }
        Process process = running.get(runKey);
        if (process == null) {
            return;
        }
        List<ProcessHandle> descendants = snapshotDescendants(process);
        try {
            killTree(process, descendants);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            forceKill(process, descendants);
        }
    }

    /** 测试探针：当前登记的进程数（按 runKey 计）。 */
    public int registeredProcesses() {
        return running.size();
    }

    private CommandResult execute(String runKey, CommandSpec spec, OutputSink sink) {
        Instant start = Instant.now();
        Capture capture = new Capture();

        ProcessBuilder builder = new ProcessBuilder(launchArgv(spec.argv()));
        builder.directory(spec.workDir().toFile());
        builder.redirectErrorStream(true);
        builder.environment().clear();
        Map<String, String> parent = System.getenv();
        for (String key : ENV_ALLOWLIST) {
            String value = parent.get(key);
            if (value != null) {
                builder.environment().put(key, value);
            }
        }
        builder.environment().putAll(spec.env());
        // 白名单与显式 env 都不能覆盖：git 缺凭据时必须立刻失败，不能挂起等输入
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");

        Process process;
        try {
            process = builder.start();
            feedStdin(process, spec.stdin());
        } catch (Exception e) {
            throw new CommandExecutionException("命令启动失败: " + spec.describe(), e);
        }

        if (runKey != null) {
            running.put(runKey, process);
        }

        Thread reader = new Thread(() -> pump(process, sink, capture),
            "cmd-output-" + process.pid());
        reader.setDaemon(true);
        reader.start();

        List<ProcessHandle> descendants = List.of();
        boolean timedOut = false;
        int exitCode = -1;
        try {
            boolean finished = process.waitFor(spec.timeout().toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                timedOut = true;
                // 在 destroy 之前快照：父进程先死时后代会被 reparent，之后再取就找不到了
                descendants = snapshotDescendants(process);
                killTree(process, descendants);
            }

            // 有界等待：即使进程树没被彻底清理，也不能让工作线程永久挂起
            if (process.waitFor(POST_KILL_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
                exitCode = process.exitValue();
            } else {
                timedOut = true;
                exitCode = -1;
            }

            // 进程已死时管道会到 EOF；即使读取线程异常，Capture.output() 也是线程安全的
            reader.join(READER_JOIN_WAIT.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            List<ProcessHandle> remaining =
                descendants.isEmpty() ? snapshotDescendants(process) : descendants;
            forceKill(process, remaining);
            throw new CommandExecutionException("命令被中断: " + spec.describe(), null);
        } finally {
            if (runKey != null) {
                running.remove(runKey, process);
            }
        }

        return new CommandResult(exitCode, timedOut,
            Duration.between(start, Instant.now()), capture.output());
    }

    /** 有内容先写，写完必定关闭；无内容也关闭，避免子进程一直等 stdin。 */
    private static void feedStdin(Process process, String stdin) {
        try (java.io.OutputStream out = process.getOutputStream()) {
            if (stdin != null) {
                out.write(stdin.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (java.io.IOException ignored) {
            // 进程已退出或未读取 stdin，不影响命令结果判定
        }
    }

    /**
     * 按字节切行再解码：{@code \r}、{@code \n} 在 UTF-8 与 GBK 里都是单字节，
     * 切行与字符集无关；每行交给 {@link OutputDecoder} 决定用 UTF-8 还是本地编码。
     */
    private static void pump(Process process, OutputSink sink, Capture capture) {
        try (InputStream in = new BufferedInputStream(process.getInputStream())) {
            ByteArrayOutputStream line = new ByteArrayOutputStream(256);
            boolean lastWasCR = false;
            int b;
            while ((b = in.read()) != -1) {
                if (b == '\r') {
                    emitLine(line, sink, capture);
                    lastWasCR = true;
                } else if (b == '\n') {
                    // \r\n 只算一次换行；真正的空行（连续 \n）仍然保留
                    if (!lastWasCR) {
                        emitLine(line, sink, capture);
                    }
                    lastWasCR = false;
                } else {
                    line.write(b);
                    lastWasCR = false;
                }
            }
            if (line.size() > 0) {
                emitLine(line, sink, capture);
            }
        } catch (Exception ignored) {
            // 进程被杀时管道会提前关闭，属于预期
        }
    }

    private static void emitLine(ByteArrayOutputStream line, OutputSink sink, Capture capture) {
        byte[] bytes = line.toByteArray();
        line.reset();
        capture.accept(OutputDecoder.decode(bytes), sink);
    }

    private static List<ProcessHandle> snapshotDescendants(Process process) {
        try {
            return process.descendants().toList();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static void killTree(Process process, List<ProcessHandle> descendants)
            throws InterruptedException {
        process.destroy();
        process.waitFor(GRACEFUL_KILL_WAIT.toMillis(), TimeUnit.MILLISECONDS);
        // 用超时前的快照，父进程死后后代已被 reparent，不能再依赖 descendants()
        descendants.forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    private static void forceKill(Process process, List<ProcessHandle> descendants) {
        descendants.forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    /**
     * Windows 上 .cmd/.bat 不是可直接 CreateProcess 的映像；用 cmd.exe /c 前缀执行。
     * 仍然保持 argv 列表，不拼接 shell 字符串；日志与异常仍描述原始 argv。
     */
    static List<String> launchArgv(List<String> argv) {
        if (!Platform.isWindows() || argv.isEmpty()) {
            return argv;
        }
        String executable = argv.get(0).toLowerCase(Locale.ROOT);
        if (!executable.endsWith(".cmd") && !executable.endsWith(".bat")) {
            return argv;
        }
        List<String> wrapped = new ArrayList<>(argv.size() + 2);
        wrapped.add("cmd.exe");
        wrapped.add("/c");
        wrapped.addAll(argv);
        return wrapped;
    }

    private static final class Capture {

        private final StringBuilder buffer = new StringBuilder();
        private boolean truncated;

        void accept(String line, OutputSink sink) {
            synchronized (this) {
                if (!truncated) {
                    if (buffer.length() + line.length() + 1 > MAX_CAPTURE_CHARS) {
                        truncated = true;
                    } else {
                        buffer.append(line).append('\n');
                    }
                }
            }
            // sink 可能很慢，不能持有锁调用
            sink.accept(line);
        }

        synchronized String output() {
            if (!truncated) {
                return buffer.toString();
            }
            return buffer + "\n…(truncated)";
        }
    }
}
