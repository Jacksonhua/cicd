package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BuildContextFactoryTriggerBranchTest {

    @Test
    void keepsExplicitBranch() {
        assertThat(BuildContextFactory.triggerBranch("develop", null, "main")).isEqualTo("develop");
    }

    @Test
    void restoresNullWhenBranchIsOnlyTheConventionDefault() {
        // 用户没有指定分支，build.branch 被默认成 main；不能把它当成固定 ref
        assertThat(BuildContextFactory.triggerBranch("main", null, "main")).isNull();
        assertThat(BuildContextFactory.triggerBranch("main", "  ", "main")).isNull();
    }

    @Test
    void keepsResolvedBranchWhenProjectExplicitlyConfiguredDefault() {
        assertThat(BuildContextFactory.triggerBranch("master", "master", "master")).isEqualTo("master");
    }

    @Test
    void keepsBranchThatDiffersFromConvention() {
        assertThat(BuildContextFactory.triggerBranch("master", null, "main")).isEqualTo("master");
    }
}
