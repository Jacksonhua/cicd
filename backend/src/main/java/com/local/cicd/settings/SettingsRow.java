package com.local.cicd.settings;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "settings")
@Getter
@Setter
@NoArgsConstructor
public class SettingsRow {

    @Id
    private Integer id;

    private Integer maxConcurrentBuilds;

    private Integer logRetentionDays;

    private Integer workspaceRetention;

    @Column(length = 300)
    private String serverBaseUrl;

    @Column(length = 64)
    private String tagTimezone;

    @Column(nullable = false)
    private LocalDateTime updatedAt;
}
