package com.local.cicd.webhook;

import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.settings.EffectiveSettings;
import com.local.cicd.settings.SettingsService;
import com.local.cicd.webhook.dto.WebhookConfigResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{id}/webhook")
public class WebhookConfigController {

    private final ProjectService projectService;
    private final ProjectSettingsResolver settingsResolver;
    private final SettingsService settingsService;
    private final WebhookTokens tokens;

    public WebhookConfigController(ProjectService projectService,
                                   ProjectSettingsResolver settingsResolver,
                                   SettingsService settingsService, WebhookTokens tokens) {
        this.projectService = projectService;
        this.settingsResolver = settingsResolver;
        this.settingsService = settingsService;
        this.tokens = tokens;
    }

    /** 只读，走前置统一认证；返回的 token 就是 GitHub 侧要填的 Secret。 */
    @GetMapping
    public WebhookConfigResponse get(@PathVariable long id) {
        Project project = projectService.get(id);
        String token = tokens.tokenFor(project.getSlug());
        String path = "/api/webhooks/" + project.getSlug() + "/" + token;
        EffectiveSettings current = settingsService.effective();
        String base = current.serverBaseUrl();
        boolean absolute = base != null && !base.isBlank();
        return new WebhookConfigResponse(
            absolute ? base + path : path,
            path,
            token,
            settingsResolver.resolve(project, null).branch(),
            absolute);
    }
}
