package com.local.cicd.pipeline;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.git.CloneResult;
import com.local.cicd.git.GitAuth;
import com.local.cicd.git.GitService;
import com.local.cicd.git.PushStatus;
import com.local.cicd.git.TagNameGenerator;
import com.local.cicd.git.TagOutcome;
import com.local.cicd.git.TagSequenceStore;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.project.ResolvedProjectSettings;
import com.local.cicd.registry.Credential;
import com.local.cicd.registry.CredentialService;
import com.local.cicd.registry.RegistryRepository;
import com.local.cicd.registry.RegistryView;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.stereotype.Service;

/**
 * M2 验收用的组合工作流：克隆工作区 → 解析 pom 版本 → 分配当天序号 → 创建注解 tag → 按项目开关推送。
 *
 * <p><b>仅用于 M2 验收，不接入流水线。</b>生产路径是 M3 的 {@code PipelineRunner}：版本号在 BUILD 阶段
 * 末尾分配，tag 在 IMAGE/PUSH 成功后由 TAG 阶段创建，每一步的成败与日志归各 {@code Stage} 负责。
 * 本类只是把 M2 的 git/exec 能力串起来做端到端验证，不写 {@code build}/{@code build_stage} 记录。
 *
 * <p>时区读取自 {@link CicdProperties#tagZone()}（默认值见 {@code CicdProperties}，可用
 * {@code CICD_TAG_TIMEZONE} 覆盖）。
 */
@Service
public class ReleaseTagWorkflow {

    private static final DateTimeFormatter DAY =
        DateTimeFormatter.ofPattern("yyMMdd", Locale.ROOT);

    private final ProjectService projectService;
    private final ProjectSettingsResolver settingsResolver;
    private final CredentialService credentialService;
    private final GitService gitService;
    private final TagSequenceStore tagSequenceStore;
    private final RegistryRepository registryRepository;
    private final CicdProperties properties;

    public ReleaseTagWorkflow(ProjectService projectService,
                              ProjectSettingsResolver settingsResolver,
                              CredentialService credentialService,
                              GitService gitService,
                              TagSequenceStore tagSequenceStore,
                              RegistryRepository registryRepository,
                              CicdProperties properties) {
        this.projectService = projectService;
        this.settingsResolver = settingsResolver;
        this.credentialService = credentialService;
        this.gitService = gitService;
        this.tagSequenceStore = tagSequenceStore;
        this.registryRepository = registryRepository;
        this.properties = properties;
    }

    /**
     * @param projectId 项目 id
     * @param buildNo   构建号，决定一次性工作区目录
     * @param ref       分支/提交；非空白时只认它（不回落 main/master），空白才走默认分支回落
     */
    public WorkflowResult run(long projectId, long buildNo, String ref) {
        Project project = projectService.get(projectId);
        ResolvedProjectSettings settings = settingsResolver.resolve(project, registryView(project));
        GitAuth auth = gitAuth(project);

        CloneResult clone = gitService.prepareWorkspace(
            buildNo, project.getSlug(), project.getRepoUrl(), ref, settings.modulePath(), auth);

        // 唯一性以 DB 的 (project_id, pom_version, seq_day) 为准，不靠数 git tag
        LocalDate today = LocalDate.now(properties.tagZone());
        String day = DAY.format(today);
        int seq = tagSequenceStore.nextSeq(projectId, clone.pomVersion(), day);
        String tag = TagNameGenerator.tag(clone.pomVersion(), today, seq);

        gitService.createAnnotatedTag(clone.workspace(), tag, "build #" + buildNo);

        // 推送是项目级开关；失败不抛异常、不回滚本地 tag，只把原因带回去
        PushStatus status = PushStatus.SKIPPED;
        String message = null;
        if (settings.tagPushEnabled()) {
            TagOutcome outcome = gitService.pushTagWithDetails(clone.workspace(), tag, auth);
            status = outcome.status();
            message = outcome.message();
        }
        return new WorkflowResult(clone, tag, status, message);
    }

    private RegistryView registryView(Project project) {
        if (project.getRegistryId() == null) {
            return null;
        }
        return registryRepository.findById(project.getRegistryId())
            .map(r -> new RegistryView(r.getHost(), r.getNamespace()))
            .orElse(null);
    }

    private GitAuth gitAuth(Project project) {
        if (project.getGitCredentialId() == null) {
            return GitAuth.none();
        }
        Credential credential = credentialService.list().stream()
            .filter(c -> c.getId().equals(project.getGitCredentialId()))
            .findFirst()
            .orElse(null);
        if (credential == null) {
            return GitAuth.none();
        }
        return new GitAuth(credential.getType(), credential.getUsername(),
            credentialService.loadSecret(credential.getId()));
    }

    /**
     * 验收结果。组件名用 {@code cloneResult}，因为 Java 不允许 record 组件叫 {@code clone}
     * （与 {@link Object#clone()} 冲突，javac 报"记录组件名 clone 非法"）。
     */
    public record WorkflowResult(CloneResult cloneResult, String tag, PushStatus pushStatus,
                                 String pushMessage) {
    }
}
