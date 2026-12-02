package com.local.cicd.exec;

@FunctionalInterface
public interface OutputSink {
    void accept(String line);
}
