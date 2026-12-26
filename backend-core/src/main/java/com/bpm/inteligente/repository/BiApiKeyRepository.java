package com.bpm.inteligente.repository;

import com.bpm.inteligente.domain.BiApiKey;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;
import java.util.Optional;

public interface BiApiKeyRepository extends MongoRepository<BiApiKey, String> {

    List<BiApiKey> findByTenantId(String tenantId);

    Optional<BiApiKey> findByKeyHashAndActivoTrue(String keyHash);
}
