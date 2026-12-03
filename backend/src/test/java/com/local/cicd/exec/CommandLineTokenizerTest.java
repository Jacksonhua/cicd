package com.local.cicd.exec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class CommandLineTokenizerTest {

    @Test
    void splitsOnWhitespace() {
        assertThat(CommandLineTokenizer.split("mvn -B clean package"))
            .containsExactly("mvn", "-B", "clean", "package");
    }

    @Test
    void keepsQuotedSegmentsTogether() {
        assertThat(CommandLineTokenizer.split("\"C:/Program Files/mvn\" -pl \"service a\" clean"))
            .containsExactly("C:/Program Files/mvn", "-pl", "service a", "clean");
    }

    @Test
    void collapsesConsecutiveSpaces() {
        assertThat(CommandLineTokenizer.split("  mvn   -B   clean  "))
            .containsExactly("mvn", "-B", "clean");
    }

    @Test
    void rejectsUnbalancedQuotes() {
        assertThatThrownBy(() -> CommandLineTokenizer.split("mvn \"-Dx=1"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("引号");
    }
}
