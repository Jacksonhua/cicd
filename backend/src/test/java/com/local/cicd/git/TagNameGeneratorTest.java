package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class TagNameGeneratorTest {

    private final LocalDate day = LocalDate.of(2026, 12, 1);

    @Test
    void padsSequenceToTwoDigits() {
        assertThat(TagNameGenerator.tag("1.2.0", day, 1)).isEqualTo("v1.2.0-261201-01");
        assertThat(TagNameGenerator.tag("1.2.0", day, 12)).isEqualTo("v1.2.0-261201-12");
    }

    @Test
    void doesNotTruncateSequenceOver99() {
        assertThat(TagNameGenerator.tag("1.2.0", day, 100)).isEqualTo("v1.2.0-261201-100");
    }

    @Test
    void keepsSnapshotQualifier() {
        assertThat(TagNameGenerator.tag("3.0.0-SNAPSHOT", day, 3))
            .isEqualTo("v3.0.0-SNAPSHOT-261201-03");
    }

    @Test
    void rejectsBlankPomVersion() {
        assertThatThrownBy(() -> TagNameGenerator.tag(" ", day, 1))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TagNameGenerator.tag(null, day, 1))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
