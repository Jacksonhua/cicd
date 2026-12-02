package com.local.cicd.config;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ConfigOutputRepository extends JpaRepository<ConfigOutput, Long> {

    List<ConfigOutput> findByProjectIdOrderBySortAscIdAsc(Long projectId);

    List<ConfigOutput> findByProjectIdAndEnabledTrueAndAnchorOrderBySortAscIdAsc(
        Long projectId, ConfigAnchor anchor);

    Optional<ConfigOutput> findByIdAndProjectId(Long id, Long projectId);

    boolean existsByProjectIdAndName(Long projectId, String name);

    boolean existsByProjectIdAndNameAndIdNot(Long projectId, String name, Long id);
}
