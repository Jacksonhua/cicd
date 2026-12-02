package com.local.cicd.git;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "tag_sequence")
@Getter
@Setter
@NoArgsConstructor
public class TagSequence {

    @EmbeddedId
    private TagSequenceId id;

    @Column(name = "last_seq", nullable = false)
    private int lastSeq;
}
