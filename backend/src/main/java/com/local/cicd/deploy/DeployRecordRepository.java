package com.local.cicd.deploy;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeployRecordRepository extends JpaRepository<DeployRecord, Long> {

    List<DeployRecord> findByProjectIdOrderByIdDesc(Long projectId);

    Optional<DeployRecord> findTopByProjectIdAndBuildIdOrderByIdDesc(Long projectId, Long buildId);
}
