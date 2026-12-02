package com.local.cicd.variable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "project_variable")
@Getter
@Setter
@NoArgsConstructor
public class ProjectVariable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long projectId;

    @Column(name = "var_key", nullable = false, length = 200)
    private String key;

    @Column(nullable = false, length = 4000)
    private String valueEnc;

    @Column(nullable = false)
    private Boolean isSecret;

    @Column(length = 500)
    private String remark;
}
