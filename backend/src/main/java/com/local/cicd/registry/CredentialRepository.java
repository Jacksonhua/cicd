package com.local.cicd.registry;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CredentialRepository extends JpaRepository<Credential, Long> {

    Optional<Credential> findByName(String name);

    boolean existsByName(String name);

    boolean existsByNameAndIdNot(String name, Long id);

    @Query(value = "select count(*) from project where git_credential_id = ?1", nativeQuery = true)
    long countProjectsUsing(long id);
}
