package com.local.cicd.registry;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RegistryRepository extends JpaRepository<Registry, Long> {

    boolean existsByName(String name);

    boolean existsByNameAndIdNot(String name, Long id);

    @Query(value = "select count(*) from project where registry_id = ?1", nativeQuery = true)
    long countProjectsUsing(long id);
}
