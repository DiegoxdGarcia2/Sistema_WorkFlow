package com.bpm.inteligente.repository;

import com.bpm.inteligente.domain.SyncDeadLetter;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;

public interface SyncDeadLetterRepository extends MongoRepository<SyncDeadLetter, String> {
    List<SyncDeadLetter> findByTenantIdOrderByFailedAtDesc(String tenantId);
}
