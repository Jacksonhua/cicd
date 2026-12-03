package com.local.cicd.build;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BuildStageRepository extends JpaRepository<BuildStage, Long> {

    List<BuildStage> findByBuildIdOrderByIdAsc(Long buildId);

    List<BuildStage> findByBuildIdAndStatus(Long buildId, StageStatus status);

    Optional<BuildStage> findByBuildIdAndStage(Long buildId, StageType stage);
}
