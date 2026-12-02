package com.local.cicd.variable;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectVariableRepository extends JpaRepository<ProjectVariable, Long> {

    List<ProjectVariable> findByProjectIdOrderByKeyAsc(Long projectId);

    Optional<ProjectVariable> findByProjectIdAndKey(Long projectId, String key);

    void deleteByProjectIdAndKey(Long projectId, String key);
}
