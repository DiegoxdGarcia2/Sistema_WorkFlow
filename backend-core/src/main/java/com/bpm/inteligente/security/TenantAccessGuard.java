package com.bpm.inteligente.security;

import com.bpm.inteligente.config.TenantContext;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Guard centralizado para validar aislamiento Multi-Tenant en controladores y servicios.
 */
@Component
public class TenantAccessGuard {

    public String requireCurrentTenant() {
        String current = TenantContext.getCurrentTenant();
        if (current == null || current.isBlank()) {
            throw new AccessDeniedException("Contexto de tenant no disponible en la sesión actual.");
        }
        return current;
    }

    public void requireTenantMatch(String requestedTenantId) {
        String current = requireCurrentTenant();
        if (requestedTenantId != null && !requestedTenantId.isBlank()
                && !Objects.equals(current, requestedTenantId)) {
            throw new AccessDeniedException("Acceso denegado: El recurso pertenece a otro tenant.");
        }
    }
}
