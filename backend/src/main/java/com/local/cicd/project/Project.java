package com.local.cicd.project;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "project")
@Getter
@Setter
@NoArgsConstructor
public class Project {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 64)
    private String slug;

    @Column(nullable = false, length = 500)
    private String repoUrl;

    private Long gitCredentialId;

    @Column(length = 200)
    private String defaultBranch;

    @Column(length = 200)
    private String modulePath;

    @Column(length = 1000)
    private String buildCommand;

    @Column(length = 200)
    private String jarGlob;

    private Boolean tagPushEnabled;

    private Long registryId;

    @Column(length = 200)
    private String imageName;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private DockerfileMode dockerfileMode;

    @Column(columnDefinition = "TEXT")
    private String dockerfileContent;

    @Column(length = 300)
    private String dockerfilePath;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private ComposeMode composeMode;

    @Column(columnDefinition = "TEXT")
    private String composeContent;

    @Column(length = 300)
    private String composePath;

    private Boolean deployEnabled;

    @Column(length = 50)
    private String envName;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
