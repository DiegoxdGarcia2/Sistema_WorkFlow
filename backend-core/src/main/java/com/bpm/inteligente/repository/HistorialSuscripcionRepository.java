package com.bpm.inteligente.repository;

import com.bpm.inteligente.domain.HistorialSuscripcion;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.List;
import java.util.Optional;

public interface HistorialSuscripcionRepository extends MongoRepository<HistorialSuscripcion, String> {
    List<HistorialSuscripcion> findByTenantIdOrderByFechaDesc(String tenantId);
    boolean existsByStripeEventId(String stripeEventId);
    Optional<HistorialSuscripcion> findByStripeSessionId(String stripeSessionId);
}
