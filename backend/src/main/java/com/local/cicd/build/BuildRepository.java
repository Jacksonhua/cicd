package com.local.cicd.build;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BuildRepository extends JpaRepository<Build, Long> {

    @Query("select coalesce(max(b.buildNo), 0) from Build b where b.projectId = :projectId")
    int maxBuildNo(@Param("projectId") long projectId);

    boolean existsByProjectIdAndStatus(Long projectId, BuildStatus status);

    List<Build> findByStatus(BuildStatus status);

    Page<Build> findByProjectId(Long projectId, Pageable pageable);

    Page<Build> findByProjectIdAndStatus(Long projectId, BuildStatus status, Pageable pageable);

    Page<Build> findByStatus(BuildStatus status, Pageable pageable);

    Optional<Build> findFirstByProjectIdOrderByBuildNoDesc(Long projectId);

    /** 构建号只在项目内唯一：URL 用 (projectId, buildNo) 定位，不用全局自增 id。 */
    Optional<Build> findByProjectIdAndBuildNo(long projectId, int buildNo);
}
