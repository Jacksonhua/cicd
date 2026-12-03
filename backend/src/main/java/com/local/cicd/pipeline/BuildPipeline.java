package com.local.cicd.pipeline;

/** 构建执行器接缝：M3 是进程内实现，将来换独立 worker 只替换这个接口的实现。 */
public interface BuildPipeline {

    void run(long buildId);
}
