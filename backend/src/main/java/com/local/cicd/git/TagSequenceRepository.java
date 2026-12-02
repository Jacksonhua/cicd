package com.local.cicd.git;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TagSequenceRepository extends JpaRepository<TagSequence, TagSequenceId> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from TagSequence t where t.id = :id")
    Optional<TagSequence> findForUpdate(@Param("id") TagSequenceId id);
}
