package com.local.cicd.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class WebhookDeliveryStoreIT extends AbstractIntegrationTest {

    @Autowired
    WebhookDeliveryStore store;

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
    void recordsOnlyOncePerProjectAndDelivery() {
        long id = project("hook-dup");

        assertThat(store.tryRecord(id, "delivery-a")).isTrue();
        assertThat(store.tryRecord(id, "delivery-a")).isFalse();
        assertThat(store.tryRecord(id, "delivery-b")).isTrue();
    }

    @Test
    void forgetAllowsRetry() {
        long id = project("hook-forget");

        assertThat(store.tryRecord(id, "delivery-c")).isTrue();
        store.forget(id, "delivery-c");
        assertThat(store.tryRecord(id, "delivery-c")).isTrue();
    }

    @Test
    void scopesDeliveriesPerProject() {
        long a = project("hook-scope-a");
        long b = project("hook-scope-b");

        assertThat(store.tryRecord(a, "same-id")).isTrue();
        assertThat(store.tryRecord(b, "same-id")).isTrue();
    }
}
