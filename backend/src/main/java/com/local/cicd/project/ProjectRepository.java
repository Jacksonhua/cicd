package com.local.cicd.project;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectRepository extends JpaRepository<Project, Long> {
    boolean existsBySlug(String slug);

    Optional<Project> findBySlug(String slug);
}
