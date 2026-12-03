package com.local.cicd.docker;

import com.local.cicd.exec.CommandResult;
import java.time.Duration;
import java.util.List;

public class DockerException extends RuntimeException {

    private final boolean timedOut;
    private final int exitCode;
    private final String output;

    public DockerException(String message, boolean timedOut, int exitCode, String output) {
        super(message);
        this.timedOut = timedOut;
        this.exitCode = exitCode;
        this.output = output == null ? "" : output;
    }

    public boolean timedOut() {
        return timedOut;
    }

    public int exitCode() {
        return exitCode;
    }

    public String output() {
        return output;
    }

    /** 命令失败的统一措辞：带退出码/超时，并附上输出末 N 行。 */
    public static DockerException of(String action, CommandResult result, Duration timeout) {
        String reason = result.timedOut()
            ? "超时 " + timeout.toSeconds() + "s"
            : "退出码 " + result.exitCode();
        String detail = tail(result.output(), 50);
        return new DockerException(action + " 失败（" + reason + "）"
            + (detail.isEmpty() ? "" : "\n" + detail),
            result.timedOut(), result.exitCode(), result.output());
    }

    /** 取输出末尾若干行（跳过空行），用于 error_message；不含 stdin 内容。 */
    public static String tail(String output, int maxLines) {
        if (output == null || output.isBlank()) {
            return "";
        }
        List<String> lines = output.lines().filter(line -> !line.isBlank()).toList();
        int from = Math.max(0, lines.size() - maxLines);
        return String.join("\n", lines.subList(from, lines.size()));
    }
}
