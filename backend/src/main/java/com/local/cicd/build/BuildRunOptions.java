package com.local.cicd.build;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** 单次构建的请求级覆盖（目前只有 tagPush）。进程重启后回落到项目设置。 */
@Component
public class BuildRunOptions {

    private final Map<Long, Boolean> tagPushOverrides = new ConcurrentHashMap<>();

    public void putTagPush(long buildId, Boolean value) {
        if (value != null) {
            tagPushOverrides.put(buildId, value);
        }
    }

    public Boolean tagPush(long buildId) {
        return tagPushOverrides.get(buildId);
    }

    public void clear(long buildId) {
        tagPushOverrides.remove(buildId);
    }
}
