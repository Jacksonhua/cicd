package com.local.cicd.build;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "build")
@Getter
@Setter
@NoArgsConstructor
public class Build {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "build_no", nullable = false)
    private Integer buildNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BuildStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false, length = 20)
    private TriggerType triggerType;

    @Column(name = "trigger_by", length = 200)
    private String triggerBy;

    @Column(length = 200)
    private String branch;

    @Column(name = "commit_sha", length = 64)
    private String commitSha;

    @Column(name = "commit_message", length = 1000)
    private String commitMessage;

    @Column(name = "pom_version", length = 100)
    private String pomVersion;

    @Column(name = "tag_name", length = 200)
    private String tagName;

    @Column(name = "image_ref", length = 500)
    private String imageRef;

    @Column(name = "artifact_path", length = 500)
    private String artifactPath;

    @Enumerated(EnumType.STRING)
    @Column(name = "current_stage", length = 20)
    private StageType currentStage;

    @Enumerated(EnumType.STRING)
    @Column(name = "error_stage", length = 20)
    private StageType errorStage;

    @Column(name = "error_message", length = 4000)
    private String errorMessage;

    @Column(name = "log_path", length = 500)
    private String logPath;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    @Column(name = "duration_ms")
    private Long durationMs;
}
