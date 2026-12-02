package com.local.cicd.exec;

public interface CommandRunner {
    CommandResult run(CommandSpec spec, OutputSink sink);
}
