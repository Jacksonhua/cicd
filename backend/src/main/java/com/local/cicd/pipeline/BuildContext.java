package com.local.cicd.pipeline;

import com.local.cicd.build.EffectiveSettings;
import com.local.cicd.build.StageType;
import com.local.cicd.build.log.BuildLog;
import com.local.cicd.project.Project;
import com.local.cicd.project.ResolvedProjectSettings;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import lombok.Getter;
import lombok.Setter;

/** 阶段之间传递产物的可变对象；不要用静态字段或数据库字段传中间结果。 */
@Getter
public class BuildContext {

    private final long buildId;
    private final long buildNo;
    private final Project project;
    private final ResolvedProjectSettings settings;
    private final EffectiveSettings effective;
    private final String triggerBranch;
    private final String triggerCommit;
    private final BuildLog log;
    private final Map<String, String> attributes = new HashMap<>();

    @Setter
    private StageType currentStage;
    @Setter
    private Path workspace;
    @Setter
    private String pomVersion;
    @Setter
    private String commitSha;
    @Setter
    private String commitSubject;
    @Setter
    private String jarPath;
    @Setter
    private String tag;
    @Setter
    private String imageRef;
    @Setter
    private Path deployDir;

    public BuildContext(long buildId, long buildNo, Project project,
                        ResolvedProjectSettings settings, EffectiveSettings effective,
                        String triggerBranch, String triggerCommit, BuildLog log) {
        this.buildId = buildId;
        this.buildNo = buildNo;
        this.project = project;
        this.settings = settings;
        this.effective = effective;
        this.triggerBranch = triggerBranch;
        this.triggerCommit = triggerCommit;
        this.log = log;
    }

    public String get(String key) {
        return attributes.get(key);
    }

    public void put(String key, String value) {
        if (value == null) {
            attributes.remove(key);
        } else {
            attributes.put(key, value);
        }
    }
}
