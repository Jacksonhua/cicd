package com.local.cicd.git;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Embeddable
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class TagSequenceId implements Serializable {

    @Column(name = "project_id")
    private Long projectId;

    @Column(name = "pom_version", length = 100, nullable = false)
    private String pomVersion;

    @Column(name = "seq_day", length = 6, nullable = false)
    private String seqDay;
}
