package com.local.cicd.build;

import com.local.cicd.build.log.FileBuildLog;
import com.local.cicd.pipeline.BuildContext;

public record BuildExecution(BuildContext context, FileBuildLog log) implements AutoCloseable {

    @Override
    public void close() {
        log.close();
    }
}
