package com.local.cicd.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.exec.ToolProperties;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class CicdPropertiesTest {

    @Test
    void fillsConventionsWhenEverythingIsNull() {
        CicdProperties p = new CicdProperties(null, null, null, null, null, null, null, null);

        assertThat(p.home()).isEqualTo("./data");
        assertThat(p.secretKey()).isEmpty();
        assertThat(p.tagZone()).isEqualTo(ZoneId.of("Asia/Shanghai"));
        assertThat(p.maxConcurrentBuildsOrDefault()).isEqualTo(2);
        assertThat(p.logRetentionDaysOrDefault()).isEqualTo(30);
        assertThat(p.workspaceRetentionOrDefault()).isEqualTo(5);
        assertThat(p.serverBaseUrl()).isEmpty();
        assertThat(p.tools()).isNotNull();
        assertThat(p.tools().mvn()).isNull();
    }

    @Test
    void keepsExplicitValues() {
        CicdProperties p = new CicdProperties("D:/cicd-data", "KEY", "UTC", 4, 7, 3,
            "https://ci.example.com", new ToolProperties("git", "C:/tools/mvn.cmd", "docker"));

        assertThat(p.home()).isEqualTo("D:/cicd-data");
        assertThat(p.tagZone()).isEqualTo(ZoneId.of("UTC"));
        assertThat(p.maxConcurrentBuildsOrDefault()).isEqualTo(4);
        assertThat(p.logRetentionDaysOrDefault()).isEqualTo(7);
        assertThat(p.workspaceRetentionOrDefault()).isEqualTo(3);
        assertThat(p.serverBaseUrl()).isEqualTo("https://ci.example.com");
        assertThat(p.tools().mvn()).isEqualTo("C:/tools/mvn.cmd");
    }

    @Test
    void rejectsInvalidTimezone() {
        CicdProperties p = new CicdProperties("./data", "KEY", "Mars/Olympus", 2, 30, 5, null, null);

        assertThatThrownBy(p::tagZone)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("CICD_TAG_TIMEZONE");
    }

    @Test
    void ignoresNonPositiveConcurrency() {
        CicdProperties p = new CicdProperties("./data", "KEY", "Asia/Shanghai", 0, -1, -5, null, null);

        assertThat(p.maxConcurrentBuildsOrDefault()).isEqualTo(2);
        assertThat(p.logRetentionDaysOrDefault()).isEqualTo(30);
        assertThat(p.workspaceRetentionOrDefault()).isEqualTo(5);
    }
}
