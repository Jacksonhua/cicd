package com.local.cicd.build;

import com.local.cicd.build.dto.RetagResponse;
import com.local.cicd.common.ApiException;
import com.local.cicd.git.GitAuth;
import com.local.cicd.git.GitService;
import com.local.cicd.git.PushStatus;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import com.local.cicd.registry.Credential;
import com.local.cicd.registry.CredentialRepository;
import com.local.cicd.registry.CredentialService;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class RetagService {

    private static final Logger log = LoggerFactory.getLogger(RetagService.class);
    private static final int MAX_MESSAGE = 800;

    private static final String CLEAR_WARNING = """
        UPDATE build_stage SET status = 'SUCCESS', message = ?, finished_at = ?
        WHERE build_id = ? AND stage = 'TAG' AND status = 'WARNING'
        """;

    private final BuildRepository builds;
    private final ProjectRepository projects;
    private final CredentialRepository credentials;
    private final CredentialService credentialService;
    private final GitService git;
    private final JdbcTemplate jdbc;

    public RetagService(BuildRepository builds, ProjectRepository projects,
                        CredentialRepository credentials, CredentialService credentialService,
                        GitService git, JdbcTemplate jdbc) {
        this.builds = builds;
        this.projects = projects;
        this.credentials = credentials;
        this.credentialService = credentialService;
        this.git = git;
        this.jdbc = jdbc;
    }

    /** 任何推送失败都降级成 status=FAILED 的正常响应，不抛异常。 */
    public RetagResponse retag(long buildId) {
        Build build = builds.findById(buildId)
            .orElseThrow(() -> ApiException.notFound("BUILD_NOT_FOUND", "构建不存在: " + buildId));

        String tag = build.getTagName();
        if (tag == null || tag.isBlank()) {
            return new RetagResponse(null, PushStatus.FAILED,
                "该构建没有 tag（TAG 阶段被跳过或失败）");
        }

        Project project = projects.findById(build.getProjectId())
            .orElseThrow(() -> ApiException.notFound("PROJECT_NOT_FOUND",
                "项目不存在: " + build.getProjectId()));

        String message = "build #" + build.getBuildNo()
            + (build.getImageRef() == null ? "" : " " + build.getImageRef());

        try {
            PushStatus status = git.repushTag(project.getSlug(), project.getRepoUrl(), tag,
                build.getCommitSha(), message, authFor(project));
            if (status == PushStatus.PUSHED) {
                clearTagWarning(buildId, "重推成功: " + tag);
                return new RetagResponse(tag, PushStatus.PUSHED, "已推送");
            }
            return new RetagResponse(tag, status, "未推送");
        } catch (RuntimeException e) {
            String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            log.warn("重推 tag 失败 build={} tag={} err={}", buildId, tag, detail);
            return new RetagResponse(tag, PushStatus.FAILED, truncate(detail));
        }
    }

    private GitAuth authFor(Project project) {
        Long credentialId = project.getGitCredentialId();
        if (credentialId == null) {
            return GitAuth.none();
        }
        Credential credential = credentials.findById(credentialId)
            .orElseThrow(() -> ApiException.notFound("CREDENTIAL_NOT_FOUND",
                "Git 凭证不存在: " + credentialId));
        return new GitAuth(credential.getType(), credential.getUsername(),
            credentialService.loadSecret(credentialId));
    }

    /** 只把 TAG 阶段的 WARNING 翻成 SUCCESS，不动构建终态（那是 M3 状态机的领地）。 */
    private void clearTagWarning(long buildId, String message) {
        try {
            jdbc.update(CLEAR_WARNING, message, LocalDateTime.now(), buildId);
        } catch (RuntimeException e) {
            log.warn("更新 TAG 阶段状态失败 build={} err={}", buildId, e.getMessage());
        }
    }

    private static String truncate(String value) {
        return value.length() <= MAX_MESSAGE ? value : value.substring(0, MAX_MESSAGE);
    }
}
