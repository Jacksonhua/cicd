package com.local.cicd.pipeline.stage;

import com.local.cicd.build.BuildService;
import com.local.cicd.build.EffectiveSettings;
import com.local.cicd.git.TagNameGenerator;
import com.local.cicd.git.TagSequenceStore;
import com.local.cicd.pipeline.BuildContext;
import com.local.cicd.pipeline.StageException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

/** 只在 BUILD 末尾调用：分配版本号并写入 build.tag_name，不创建 git tag。 */
@Component
public class TagAllocator {

    private static final int RESERVE_ATTEMPTS = 2;

    private final BuildService buildService;
    private final TagSequenceStore sequenceStore;

    public TagAllocator(BuildService buildService, TagSequenceStore sequenceStore) {
        this.buildService = buildService;
        this.sequenceStore = sequenceStore;
    }

    public String allocate(BuildContext ctx) {
        String pomVersion = ctx.getPomVersion();
        if (pomVersion == null || pomVersion.isBlank()) {
            throw new StageException("缺少 pom 版本，无法分配 tag（请检查 CLONE 阶段）");
        }
        EffectiveSettings effective = ctx.getEffective();
        for (int attempt = 0; attempt < RESERVE_ATTEMPTS; attempt++) {
            int seq = sequenceStore.nextSeq(ctx.getProject().getId(), pomVersion, effective.day());
            String candidate = TagNameGenerator.tag(pomVersion, effective.today(), seq);
            try {
                buildService.reserveTag(ctx.getBuildId(), candidate);
                ctx.getLog().line("已分配版本号: " + candidate);
                return candidate;
            } catch (DataIntegrityViolationException e) {
                ctx.getLog().line("tag 名冲突，重试: " + candidate);
            }
        }
        throw new StageException("tag 名称连续冲突两次，放弃分配");
    }
}
