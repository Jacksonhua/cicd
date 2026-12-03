package com.local.cicd.build;

import com.local.cicd.exec.CommandRunner;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Component;

@Component
public class BuildCancelRegistry {

    private final CommandRunner commandRunner;
    private final Map<Long, AtomicBoolean> flags = new ConcurrentHashMap<>();

    public BuildCancelRegistry(CommandRunner commandRunner) {
        this.commandRunner = commandRunner;
    }

    public static String runKey(long buildId) {
        return "build-" + buildId;
    }

    public void arm(long buildId) {
        flags.computeIfAbsent(buildId, key -> new AtomicBoolean(false));
    }

    public boolean isCancelled(long buildId) {
        AtomicBoolean flag = flags.get(buildId);
        return flag != null && flag.get();
    }

    public void requestCancel(long buildId) {
        flags.computeIfAbsent(buildId, key -> new AtomicBoolean(false)).set(true);
        commandRunner.cancel(runKey(buildId));
    }

    public void clear(long buildId) {
        flags.remove(buildId);
    }
}
