package com.local.cicd.project;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.registry.RegistryView;
import org.junit.jupiter.api.Test;

class ProjectSettingsResolverTest {

    private final ProjectSettingsResolver resolver = new ProjectSettingsResolver();

    private Project minimal() {
        Project p = new Project();
        p.setName("Demo");
        p.setSlug("demo");
        p.setRepoUrl("https://example.com/demo.git");
        return p;
    }

    @Test
    void appliesConventionsWhenEverythingIsNull() {
        ResolvedProjectSettings s = resolver.resolve(minimal(), null);

        assertThat(s.branch()).isEqualTo("main");
        assertThat(s.buildCommand())
            .isEqualTo("mvn -B -DskipTests -Dfile.encoding=UTF-8 clean package");
        assertThat(s.jarGlob()).isEqualTo("target/*.jar");
        assertThat(s.dockerfilePath()).isEqualTo("Dockerfile");
        assertThat(s.composeFileName()).isEqualTo("docker-compose.yml");
        assertThat(s.imageRepo()).isEqualTo("demo");
        assertThat(s.tagPushEnabled()).isTrue();
        assertThat(s.deployEnabled()).isTrue();
        assertThat(s.envName()).isEqualTo("prod");
    }

    @Test
    void explicitValuesWin() {
        Project p = minimal();
        p.setDefaultBranch("develop");
        p.setJarGlob("target/app.jar");
        p.setImageName("shop-api");
        p.setTagPushEnabled(false);
        p.setDeployEnabled(false);
        p.setEnvName("staging");
        p.setComposePath("deploy/compose.yml");

        ResolvedProjectSettings s = resolver.resolve(p, null);

        assertThat(s.branch()).isEqualTo("develop");
        assertThat(s.jarGlob()).isEqualTo("target/app.jar");
        assertThat(s.composeFileName()).isEqualTo("deploy/compose.yml");
        assertThat(s.imageRepo()).isEqualTo("shop-api");
        assertThat(s.tagPushEnabled()).isFalse();
        assertThat(s.deployEnabled()).isFalse();
        assertThat(s.envName()).isEqualTo("staging");
    }

    @Test
    void buildCommandAddsModuleFlags() {
        Project p = minimal();
        p.setModulePath("service-a");

        assertThat(resolver.resolve(p, null).buildCommand())
            .isEqualTo("mvn -B -DskipTests -Dfile.encoding=UTF-8 -pl service-a -am clean package");
    }

    @Test
    void normalizesModulePathToRepoRelative() {
        Project p = minimal();
        p.setModulePath("/backend/");

        ResolvedProjectSettings s = resolver.resolve(p, null);

        // 多打的斜杠不该让 CLONE 阶段报"非法的模块路径"
        assertThat(s.modulePath()).isEqualTo("backend");
        assertThat(s.buildCommand())
            .isEqualTo("mvn -B -DskipTests -Dfile.encoding=UTF-8 -pl backend -am clean package");
    }

    @Test
    void normalizesWindowsSeparatorsAndBareSeparator() {
        Project p = minimal();
        p.setModulePath("backend\\service-a");
        assertThat(resolver.resolve(p, null).modulePath()).isEqualTo("backend/service-a");

        p.setModulePath("/");
        assertThat(resolver.resolve(p, null).modulePath()).isNull();
    }

    @Test
    void customBuildCommandIsUsedVerbatim() {
        Project p = minimal();
        p.setModulePath("service-a");
        p.setBuildCommand("mvn -B clean package -DskipTests");

        assertThat(resolver.resolve(p, null).buildCommand())
            .isEqualTo("mvn -B clean package -DskipTests");
    }

    @Test
    void composesImageRepoWithRegistryNamespace() {
        Project p = minimal();

        assertThat(resolver.resolve(p, new RegistryView("registry.example.com", "team")).imageRepo())
            .isEqualTo("registry.example.com/team/demo");
    }

    @Test
    void fallsBackToSlugWhenNamespaceMissing() {
        Project p = minimal();
        p.setImageName("shop-api");

        assertThat(resolver.resolve(p, new RegistryView("registry.example.com", null)).imageRepo())
            .isEqualTo("registry.example.com/demo/shop-api");
    }

    @Test
    void blankValuesFallBackToConventions() {
        Project p = minimal();
        p.setDefaultBranch("  ");
        p.setJarGlob("");
        p.setBuildCommand("   ");
        p.setModulePath(" ");
        p.setComposePath("");
        p.setDockerfilePath("  ");

        ResolvedProjectSettings s = resolver.resolve(p, null);

        assertThat(s.branch()).isEqualTo("main");
        assertThat(s.jarGlob()).isEqualTo("target/*.jar");
        assertThat(s.buildCommand())
            .isEqualTo("mvn -B -DskipTests -Dfile.encoding=UTF-8 clean package");
        assertThat(s.modulePath()).isNull();
        assertThat(s.composeFileName()).isEqualTo("docker-compose.yml");
        assertThat(s.dockerfilePath()).isEqualTo("Dockerfile");
    }

    @Test
    void normalizesRegistryHost() {
        Project p = minimal();

        assertThat(resolver.resolve(p, new RegistryView("https://registry.example.com/", "team"))
            .imageRepo())
            .isEqualTo("registry.example.com/team/demo");
        assertThat(resolver.resolve(p, new RegistryView("http://registry.example.com", null))
            .imageRepo())
            .isEqualTo("registry.example.com/demo/demo");
    }
}
