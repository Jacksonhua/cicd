package com.local.cicd.pipeline.stage;

import com.local.cicd.build.GitAuthProvider;
import com.local.cicd.build.StageType;
import com.local.cicd.git.GitService;
import com.local.cicd.git.PushStatus;
import com.local.cicd.git.TagOutcome;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.Stage;
import com.local.cicd.pipeline.StageException;
import com.local.cicd.pipeline.StageResult;
import org.springframework.stereotype.Component;

/** 只负责创建/推送 git tag；版本号由 BUILD 末尾的 TagAllocator 写入 ctx.tag。 */
@Component
public class TagStage implements Stage {

    private final GitService gitService;
    private final GitAuthProvider gitAuthProvider;

    public TagStage(GitService gitService, GitAuthProvider gitAuthProvider) {
        this.gitService = gitService;
        this.gitAuthProvider = gitAuthProvider;
    }

    @Override
    public StageType type() {
        return StageType.TAG;
    }

    @Override
    public StageResult run(BuildContext ctx) {
        String tag = ctx.getTag();
        if (tag == null || tag.isBlank()) {
            throw new StageException("版本号未分配（BUILD 阶段未完成）");
        }

        gitService.createAnnotatedTag(ctx.getWorkspace(), tag, "build #" + ctx.getBuildNo());
        ctx.getLog().line("已创建本地 tag: " + tag);

        if (!ctx.getEffective().tagPushEnabled()) {
            return StageResult.skipped("tag 推送已关闭（tag " + tag + " 仅本地）");
        }

        TagOutcome outcome = gitService.pushTagWithDetails(ctx.getWorkspace(), tag,
            gitAuthProvider.forProject(ctx.getProject()));
        if (outcome.status() == PushStatus.PUSHED) {
            return StageResult.ok("tag " + tag + " 已推送");
        }
        return StageResult.warning("tag 推送失败（本地 tag 已创建）: " + outcome.message());
    }
}
