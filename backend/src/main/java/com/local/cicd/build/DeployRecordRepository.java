package com.local.cicd.build;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeployRecordRepository extends JpaRepository<DeployRecord, Long> {

    List<DeployRecord> findByProjectIdOrderByIdDesc(Long projectId);
}
