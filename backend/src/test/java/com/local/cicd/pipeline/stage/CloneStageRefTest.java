package com.local.cicd.pipeline.stage;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 契约 §9：显式 ref 不回落；未指定时必须把项目 defaultBranch 的原值（可能为 null）交给 GitService。 */
class CloneStageRefTest {

    @Test
    void explicitCommitWins() {
        assertThat(CloneStage.resolveRef("abc1234", "develop", "main")).isEqualTo("abc1234");
    }

    @Test
    void explicitBranchWins() {
        assertThat(CloneStage.resolveRef(null, "develop", "main")).isEqualTo("develop");
    }

    @Test
    void keepsNullDefaultBranchSoGitServiceCanFallBackToMaster() {
        assertThat(CloneStage.resolveRef(null, null, null)).isNull();
    }

    @Test
    void usesConfiguredDefaultBranchAsIs() {
        assertThat(CloneStage.resolveRef(" ", " ", "release/1.2")).isEqualTo("release/1.2");
    }
}
