package com.local.cicd.deploy;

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
@Table(name = "deploy_record")
@Getter
@Setter
@NoArgsConstructor
public class DeployRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "build_id")
    private Long buildId;

    @Column(name = "image_ref", length = 500)
    private String imageRef;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DeployStatus status;

    @Column(length = 4000)
    private String message;

    @Column(name = "config_snapshot", columnDefinition = "TEXT")
    private String configSnapshot;

    @Column(name = "compose_snapshot", columnDefinition = "TEXT")
    private String composeSnapshot;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
