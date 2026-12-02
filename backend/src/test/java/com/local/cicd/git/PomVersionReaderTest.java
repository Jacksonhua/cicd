package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class PomVersionReaderTest {

    private final PomVersionReader reader = new PomVersionReader();

    private String fixture(String name) {
        return Path.of("src/test/resources/pom/" + name).toString();
    }

    @Test
    void readsDirectVersion() {
        assertThat(reader.read(Path.of(fixture("single.xml")))).isEqualTo("1.2.0");
    }

    @Test
    void fallsBackToParentVersion() {
        assertThat(reader.read(Path.of(fixture("inherited.xml")))).isEqualTo("2.5.1");
    }

    @Test
    void interpolatesProperties() {
        assertThat(reader.read(Path.of(fixture("revision.xml")))).isEqualTo("3.0.0-SNAPSHOT");
    }

    @Test
    void failsOnUnresolvablePlaceholder() {
        assertThatThrownBy(() -> reader.parse("""
            <project><version>${missing}</version></project>
            """))
            .isInstanceOf(PomVersionException.class)
            .hasMessageContaining("missing");
    }

    @Test
    void prefersProjectVersionOverParentVersion() {
        assertThat(reader.read(Path.of(fixture("both.xml")))).isEqualTo("3.1.0");
    }

    @Test
    void failsOnBlankVersion() {
        assertThatThrownBy(() -> reader.parse("""
            <project><version></version></project>
            """))
            .isInstanceOf(PomVersionException.class);
    }

    @Test
    void failsWhenNoVersionAnywhere() {
        assertThatThrownBy(() -> reader.parse("""
            <project><artifactId>x</artifactId></project>
            """))
            .isInstanceOf(PomVersionException.class);
    }
}
