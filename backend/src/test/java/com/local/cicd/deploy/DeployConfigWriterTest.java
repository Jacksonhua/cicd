package com.local.cicd.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.common.ApiException;
import com.local.cicd.config.ConfigAnchor;
import com.local.cicd.config.ConfigFormat;
import com.local.cicd.config.ConfigOutput;
import com.local.cicd.config.RendererRegistry;
import com.local.cicd.variable.RenderedVariable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DeployConfigWriterTest {

    @TempDir
    Path deployDir;

    private final DeployConfigWriter writer = new DeployConfigWriter(new RendererRegistry());

    private List<RenderedVariable> variables() {
        return List.of(
            new RenderedVariable("spring.datasource.password", "db-pass", true),
            new RenderedVariable("app.port", "8080", false));
    }

    private ConfigOutput output(String name, ConfigFormat format, String targetPath, String template) {
        ConfigOutput o = new ConfigOutput();
        o.setName(name);
        o.setFormat(format);
        o.setAnchor(ConfigAnchor.DEPLOY);
        o.setTargetPath(targetPath);
        o.setTemplate(template);
        o.setEnabled(true);
        o.setSort(0);
        return o;
    }

    @Test
    void writesRealSecretValuesToDiskButMasksTheSnapshot() throws IOException {
        List<DeployConfigWriter.WrittenFile> files = writer.write(deployDir,
            List.of(output("prod-yml", ConfigFormat.YML, "config/application-prod.yml", null)),
            variables());

        String onDisk = Files.readString(deployDir.resolve("config/application-prod.yml"));
        assertThat(onDisk).contains("password: db-pass");
        assertThat(onDisk).contains("port: '8080'");

        assertThat(files).hasSize(1);
        assertThat(files.get(0).targetPath()).isEqualTo("config/application-prod.yml");
        assertThat(files.get(0).maskedContent())
            .contains("password: '********'")
            .doesNotContain("db-pass");
    }

    @Test
    void writesEnvOutputWithUpperSnakeKeys() throws IOException {
        writer.write(deployDir,
            List.of(output("env", ConfigFormat.ENV, ".env", null)), variables());

        assertThat(Files.readString(deployDir.resolve(".env")))
            .isEqualTo("APP_PORT=8080\nSPRING_DATASOURCE_PASSWORD=db-pass\n");
    }

    @Test
    void writesCustomTemplateInsideDeployDirectory() throws IOException {
        writer.write(deployDir,
            List.of(output("custom", ConfigFormat.CUSTOM, "conf/app.conf",
                "port={{app.port}}\n")), variables());

        assertThat(Files.readString(deployDir.resolve("conf/app.conf"))).isEqualTo("port=8080\n");
    }

    @Test
    void usesLfOnlyEvenOnWindows() throws IOException {
        writer.write(deployDir,
            List.of(output("prop", ConfigFormat.PROPERTIES, "config/app.properties", null)),
            variables());

        assertThat(Files.readString(deployDir.resolve("config/app.properties")))
            .doesNotContain("\r");
    }

    @Test
    void rejectsTargetPathEscapingDeployDirectory() {
        assertThatThrownBy(() -> writer.write(deployDir,
            List.of(output("bad", ConfigFormat.ENV, "../outside.env", null)), variables()))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("越界");
    }

    @Test
    void scrubReplacesKnownSecretValuesAnywhere() {
        String scrubbed = DeployConfigWriter.scrub(
            "password=db-pass\nurl=jdbc:mysql://db/x", variables());

        assertThat(scrubbed).contains("password=********").doesNotContain("db-pass");
    }
}
