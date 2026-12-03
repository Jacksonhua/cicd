package com.local.cicd.exec;

public interface CommandRunner {

    CommandResult run(CommandSpec spec, OutputSink sink);

    /**
     * 带 runKey 的执行：同一个 key 的进程会被登记，cancel(key) 可直接终止整棵进程树。
     * runKey 为 null 时等价于不带 key。
     */
    CommandResult run(String runKey, CommandSpec spec, OutputSink sink);

    /** 终止该 runKey 下正在运行的进程；不存在时是空操作。 */
    void cancel(String runKey);
}
