package com.bpm.inteligente.controller;

import com.bpm.inteligente.config.TenantContext;
import com.bpm.inteligente.domain.enums.PlanSuscripcion;
import com.bpm.inteligente.service.StripeSubscriptionService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/subscriptions")
@RequiredArgsConstructor
public class SubscriptionController {

    private final StripeSubscriptionService subscriptionService;

    @Autowired(required = false)
    private Environment springEnv;

    @GetMapping("/plans")
    public List<Map<String, Object>> listarPlanes() {
        return subscriptionService.obtenerCatalogoPlanes();
    }

    @GetMapping("/status")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    public Map<String, Object> obtenerEstado(@RequestParam(required = false) String tenantId) {
        String resolvedTenant = resolveTenantId(tenantId);
        return subscriptionService.obtenerEstadoSuscripcion(resolvedTenant);
    }

    @PostMapping("/checkout")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public Map<String, Object> crearCheckout(@RequestBody CheckoutRequest request) {
        String tenantId = resolveTenantId(request.getTenantId());
        PlanSuscripcion plan = PlanSuscripcion.valueOf(request.getPlan().toUpperCase().trim());
        return subscriptionService.crearSesionCheckout(tenantId, plan, request.getInterval(), request.getCurrency());
    }

    @PostMapping("/verify-session")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public Map<String, Object> verificarSesion(@RequestBody VerifySessionRequest request) {
        String tenantId = resolveTenantId(request.getTenantId());
        return subscriptionService.verificarSesionCheckout(
                tenantId,
                request.getSessionId(),
                request.getCardLast4(),
                request.getCardBrand(),
                request.getCardHolder(),
                request.getNitFacturacion(),
                request.getEmailFacturacion());
    }

    @PostMapping("/configure-key")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public Map<String, Object> configurarLlaveStripe(@RequestBody ConfigureKeyRequest request) {
        if (springEnv != null && Arrays.asList(springEnv.getActiveProfiles()).contains("prod")) {
            throw new AccessDeniedException("La configuración dinámica de llaves Stripe está deshabilitada en producción.");
        }
        return subscriptionService.configurarStripeKey(request.getSecretKey(), request.getWebhookSecret());
    }

    @PostMapping("/portal")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public Map<String, Object> abrirPortal(@RequestBody(required = false) TenantOnlyRequest request) {
        String tenantId = resolveTenantId(request != null ? request.getTenantId() : null);
        return subscriptionService.crearPortalCliente(tenantId);
    }

    @PostMapping("/cancel")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public Map<String, Object> actualizarCancelacion(@RequestBody CancelRequest request) {
        String tenantId = resolveTenantId(request.getTenantId());
        return subscriptionService.actualizarCancelacionPeriodo(tenantId, request.isCancelarAlFinalizar());
    }

    @PostMapping("/webhook")
    public ResponseEntity<Map<String, Object>> recibirWebhook(
            @RequestBody String payload,
            @RequestHeader(value = "Stripe-Signature", required = false) String sigHeader) {
        return ResponseEntity.ok(subscriptionService.procesarWebhook(payload, sigHeader));
    }

    private String resolveTenantId(String explicitTenantId) {
        String current = TenantContext.getCurrentTenant();
        if (explicitTenantId != null && !explicitTenantId.isBlank()) {
            if (current != null && !current.isBlank() && !Objects.equals(current, explicitTenantId)) {
                throw new AccessDeniedException("Acceso denegado: No puedes gestionar la suscripción de otro tenant.");
            }
            return explicitTenantId;
        }
        return current;
    }

    @Data
    public static class CheckoutRequest {
        private String tenantId;
        private String plan;
        private String interval = "MONTH"; // MONTH | YEAR
        private String currency = "USD";   // USD | BOB
    }

    @Data
    public static class VerifySessionRequest {
        private String tenantId;
        private String sessionId;
        private String cardLast4;
        private String cardBrand;
        private String cardHolder;
        private String nitFacturacion;
        private String emailFacturacion;
    }

    @Data
    public static class ConfigureKeyRequest {
        private String secretKey;
        private String webhookSecret;
    }

    @Data
    public static class TenantOnlyRequest {
        private String tenantId;
    }

    @Data
    public static class CancelRequest {
        private String tenantId;
        private boolean cancelarAlFinalizar = true;
    }
}
