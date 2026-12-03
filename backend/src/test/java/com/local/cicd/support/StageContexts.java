package com.local.cicd.support;

import com.local.cicd.build.EffectiveSettings;
import com.local.cicd.build.log.BuildLog;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import java.nio.file.Path;
import java.time.ZoneId;

public final class StageContexts {

    private StageContexts() {
    }

    /**
     * IMAGE 阶段的前置条件：工作区已就绪（CLONE 产物）、tag 已生成（TAG 产物）。
     * 若 M3 的 BuildContext 构造顺序与此不同，只改这里。
     */
    public static BuildContext image(Path workspace, Project project,
                                     ResolvedProjectSettings settings, String tag,
                                     BuildLog log) {
        EffectiveSettings effective = new EffectiveSettings(settings.slug(), settings.branch(),
            settings.buildCommand(), settings.jarGlob(), settings.modulePath(),
            settings.dockerfilePath(), settings.composeFileName(), settings.imageRepo(),
            settings.tagPushEnabled(), settings.deployEnabled(), settings.envName(),
            ZoneId.of("Asia/Shanghai"), workspace.getParent(), 2, 30, 5);
        BuildContext ctx = new BuildContext(1L, 1L, project, settings, effective,
            "main", "0123456789abcdef", log);
        ctx.setWorkspace(workspace);
        ctx.setTag(tag);
        return ctx;
    }
}
