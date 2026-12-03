package com.local.cicd.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.config.RendererRegistry;
import com.local.cicd.variable.RenderedVariable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EnvFileWriterTest {

    @TempDir
    Path deployDir;

    private final EnvFileWriter writer = new EnvFileWriter(new RendererRegistry());

    private List<RenderedVariable> variables() {
        return List.of(
            new RenderedVariable("spring.datasource.password", "db-pass", true),
            new RenderedVariable("app.port", "8080", false));
    }

    @Test
    void createsEnvFileWithProfileActive() throws IOException {
        EnvFileWriter.EnvFile env = writer.write(deployDir, variables(), "prod");

        assertThat(Files.readString(env.path())).isEqualTo("""
            APP_PORT=8080
            SPRING_DATASOURCE_PASSWORD=db-pass
            SPRING_PROFILES_ACTIVE=prod
            """);
        assertThat(env.maskedContent()).contains("SPRING_DATASOURCE_PASSWORD=\"********\"");
    }

    @Test
    void defaultsProfileToProdWhenEnvNameBlank() throws IOException {
        EnvFileWriter.EnvFile env = writer.write(deployDir, List.of(), "  ");

        assertThat(Files.readString(env.path())).isEqualTo("SPRING_PROFILES_ACTIVE=prod\n");
    }

    @Test
    void keepsKeysAndCommentsThatAreNotInTheVariableTable() throws IOException {
        Files.writeString(deployDir.resolve(".env"), """
            # 手工维护：compose 变量替换用
            DB_HOST=mysql
            APP_PORT=1
            """);

        writer.write(deployDir, variables(), "prod");

        assertThat(Files.readString(deployDir.resolve(".env"))).isEqualTo("""
            # 手工维护：compose 变量替换用
            DB_HOST=mysql
            APP_PORT=8080
            SPRING_DATASOURCE_PASSWORD=db-pass
            SPRING_PROFILES_ACTIVE=prod
            """);
    }

    @Test
    void overridesUserDefinedProfileActive() throws IOException {
        Files.writeString(deployDir.resolve(".env"), "SPRING_PROFILES_ACTIVE=dev\n");

        writer.write(deployDir, List.of(
            new RenderedVariable("spring.profiles.active", "dev", false)), "prod");

        assertThat(Files.readString(deployDir.resolve(".env")))
            .isEqualTo("SPRING_PROFILES_ACTIVE=prod\n");
    }

    @Test
    void collapsesDuplicateKeysToTheLastWrittenLine() throws IOException {
        Files.writeString(deployDir.resolve(".env"), "APP_PORT=1\nAPP_PORT=2\nOTHER=keep\n");

        writer.write(deployDir, List.of(new RenderedVariable("app.port", "8080", false)), "prod");

        assertThat(Files.readString(deployDir.resolve(".env"))).isEqualTo("""
            APP_PORT=8080
            OTHER=keep
            SPRING_PROFILES_ACTIVE=prod
            """);
    }

    @Test
    void normalizesCrlfFileBeforeMerging() throws IOException {
        Files.writeString(deployDir.resolve(".env"), "DB_HOST=mysql\r\nAPP_PORT=1\r\n");

        writer.write(deployDir, List.of(new RenderedVariable("app.port", "8080", false)), "prod");

        assertThat(Files.readString(deployDir.resolve(".env")))
            .doesNotContain("\r")
            .contains("DB_HOST=mysql\nAPP_PORT=8080\nSPRING_PROFILES_ACTIVE=prod\n");
    }

    @Test
    void quotesValuesThatNeedQuoting() throws IOException {
        writer.write(deployDir,
            List.of(new RenderedVariable("app.name", "my shop", false)), "prod");

        assertThat(Files.readString(deployDir.resolve(".env")))
            .contains("APP_NAME=\"my shop\"");
    }
}
