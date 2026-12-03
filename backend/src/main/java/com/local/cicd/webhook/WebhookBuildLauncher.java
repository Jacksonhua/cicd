package com.local.cicd.webhook;

import com.local.cicd.build.Build;
import com.local.cicd.build.BuildService;
import com.local.cicd.build.TriggerType;
import com.local.cicd.build.dto.BuildRequest;
import com.local.cicd.project.Project;
import org.springframework.stereotype.Component;

/** M6 唯一调用 BuildService 的地方：M3 签名若变，只改这个类。 */
@Component
public class WebhookBuildLauncher {

    private final BuildService buildService;

    public WebhookBuildLauncher(BuildService buildService) {
        this.buildService = buildService;
    }

    public Build launch(Project project, WebhookEvent event) {
        return buildService.create(
            project.getId(),
            new BuildRequest(event.branch(), event.commitSha(), null),
            TriggerType.WEBHOOK,
            event.pusher() == null ? "webhook" : event.pusher());
    }
}
