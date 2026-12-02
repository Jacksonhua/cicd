package com.local.cicd.git;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class TagSequenceStoreIT extends AbstractIntegrationTest {

    @Autowired
    TagSequenceStore store;

    @Autowired
    ProjectRepository projects;

    private long project(String slug) {
        Project p = new Project();
        p.setName(slug);
        p.setSlug(slug);
        p.setRepoUrl("https://example.com/" + slug + ".git");
        return projects.save(p).getId();
    }

    @Test
    void incrementsWithinSameDayAndVersion() {
        long id = project("seq-a");

        assertThat(store.nextSeq(id, "1.0.0", "261201")).isEqualTo(1);
        assertThat(store.nextSeq(id, "1.0.0", "261201")).isEqualTo(2);
        assertThat(store.nextSeq(id, "1.0.0", "261201")).isEqualTo(3);
    }

    @Test
    void isolatesByDayAndVersionAndProject() {
        long a = project("seq-b");
        long b = project("seq-c");

        assertThat(store.nextSeq(a, "1.0.0", "261201")).isEqualTo(1);
        assertThat(store.nextSeq(a, "1.0.0", "261202")).isEqualTo(1);
        assertThat(store.nextSeq(a, "2.0.0", "261201")).isEqualTo(1);
        assertThat(store.nextSeq(b, "1.0.0", "261201")).isEqualTo(1);
    }
}
