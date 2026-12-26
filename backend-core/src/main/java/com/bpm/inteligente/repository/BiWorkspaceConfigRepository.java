package com.bpm.inteligente.repository;

import com.bpm.inteligente.domain.BiWorkspaceConfig;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Optional;

public interface BiWorkspaceConfigRepository extends MongoRepository<BiWorkspaceConfig, String> {

    Optional<BiWorkspaceConfig> findByTenantId(String tenantId);
}
