package com.local.cicd.exec;

public interface CommandRunner {
    CommandResult run(CommandSpec spec, OutputSink sink);

    default CommandResult run(String runKey, CommandSpec spec, OutputSink sink) {
        return run(spec, sink);
    }

    default void cancel(String runKey) {
        // 默认空实现；Task 9 由 ProcessCommandRunner 实现真正的进程树终止
    }
}
