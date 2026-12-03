package com.local.cicd.pipeline.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.pipeline.StageException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JarResolverTest {

    @TempDir
    Path workspace;

    private final JarResolver resolver = new JarResolver();

    @Test
    void findsSingleJarRelativeToModule() throws Exception {
        Files.createDirectories(workspace.resolve("service-a/target"));
        Files.writeString(workspace.resolve("service-a/target/app-1.0.0.jar"), "x");

        String path = resolver.resolve(workspace, "service-a", "target/*.jar");

        assertThat(path).isEqualTo("service-a/target/app-1.0.0.jar");
    }

    @Test
    void excludesSourcesJavadocAndOriginal() throws Exception {
        Path target = workspace.resolve("target");
        Files.createDirectories(target);
        Files.writeString(target.resolve("app.jar"), "x");
        Files.writeString(target.resolve("app-sources.jar"), "x");
        Files.writeString(target.resolve("app-javadoc.jar"), "x");
        Files.writeString(target.resolve("app.jar.original"), "x");

        assertThat(resolver.resolve(workspace, null, "target/*.jar")).isEqualTo("target/app.jar");
    }

    @Test
    void failsWhenNothingMatched() throws Exception {
        Files.createDirectories(workspace.resolve("target"));

        assertThatThrownBy(() -> resolver.resolve(workspace, null, "target/*.jar"))
            .isInstanceOf(StageException.class)
            .hasMessageContaining("未匹配到");
    }

    @Test
    void failsWithCandidatesWhenMultipleMatched() throws Exception {
        Path target = workspace.resolve("target");
        Files.createDirectories(target);
        Files.writeString(target.resolve("app.jar"), "x");
        Files.writeString(target.resolve("admin.jar"), "x");

        assertThatThrownBy(() -> resolver.resolve(workspace, null, "target/*.jar"))
            .isInstanceOf(StageException.class)
            .hasMessageContaining("多个 jar")
            .hasMessageContaining("admin.jar")
            .hasMessageContaining("app.jar");
    }
}
