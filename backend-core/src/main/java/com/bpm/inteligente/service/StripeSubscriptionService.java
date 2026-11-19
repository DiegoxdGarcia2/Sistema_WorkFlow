package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.HistorialSuscripcion;
import com.bpm.inteligente.domain.Tenant;
import com.bpm.inteligente.domain.enums.EstadoSuscripcion;
import com.bpm.inteligente.domain.enums.PlanSuscripcion;
import com.bpm.inteligente.dto.DomainMapper;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.exception.ResourceNotFoundException;
import com.bpm.inteligente.repository.HistorialSuscripcionRepository;
import com.bpm.inteligente.repository.TenantRepository;
import com.stripe.Stripe;
import com.stripe.model.Customer;
import com.stripe.model.Event;
import com.stripe.model.EventDataObjectDeserializer;
import com.stripe.model.Invoice;
import com.stripe.model.StripeObject;
import com.stripe.model.Subscription;
import com.stripe.model.checkout.Session;
import com.stripe.net.Webhook;
import com.stripe.param.CustomerCreateParams;
import com.stripe.param.SubscriptionUpdateParams;
import com.stripe.param.checkout.SessionCreateParams;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Servicio SaaS de Suscripciones con Stripe Billing Multi-Moneda (USD internacional y BOB Bolivia).
 * Incluye modo de simulación controlada para desarrollo y defensa universitaria cuando no hay llaves Stripe.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StripeSubscriptionService {

    private final TenantRepository tenantRepo;
    private final HistorialSuscripcionRepository historialRepo;
    private final SubscriptionQuotaService quotaService;
    private final AuditService auditService;
    private final EmailNotificationService emailService;

    @Value("${stripe.secret-key:}")
    private String stripeSecretKey;

    @Value("${stripe.publishable-key:}")
    private String stripePublishableKey;

    @Value("${stripe.webhook-secret:}")
    private String stripeWebhookSecret;

    @Value("${stripe.frontend-url:http://localhost:4200}")
    private String frontendUrl;

    /** Registro temporal en memoria de sesiones simuladas en entorno local/demo */
    private final Map<String, Map<String, String>> pendingSimulatedSessions = new ConcurrentHashMap<>();

    public boolean isLiveStripeConfigured() {
        return stripeSecretKey != null && !stripeSecretKey.isBlank() && !stripeSecretKey.startsWith("sk_placeholder");
    }

    public Map<String, Object> configurarStripeKey(String secretKey, String webhookSecret) {
        if (secretKey != null && !secretKey.isBlank()) {
            String trimmed = secretKey.trim();
            if (!trimmed.startsWith("sk_test_") && !trimmed.startsWith("sk_live_") && !trimmed.startsWith("rk_")) {
                throw new BusinessRuleException("La llave secreta de Stripe debe iniciar con sk_test_ o sk_live_.");
            }
            this.stripeSecretKey = trimmed;
        } else {
            this.stripeSecretKey = "";
        }
        if (webhookSecret != null) {
            this.stripeWebhookSecret = webhookSecret.trim();
        }
        log.info("Configuración dinámica Stripe actualizada (liveMode={})", isLiveStripeConfigured());
        return Map.of(
                "stripeLiveMode", isLiveStripeConfigured(),
                "mensaje", isLiveStripeConfigured()
                        ? "Stripe Live/Test API activado. Los pagos redirigirán a checkout.stripe.com."
                        : "Modo Sandbox / Pasarela Local interactiva activada."
        );
    }

    public List<Map<String, Object>> obtenerCatalogoPlanes() {
        List<Map<String, Object>> catalog = new ArrayList<>();
        for (PlanSuscripcion plan : PlanSuscripcion.values()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("codigo", plan.name());
            item.put("nombreComercial", plan.getNombreComercial());
            item.put("precioMensualUsd", plan.getPrecioMensualUsd());
            item.put("precioAnualUsd", plan.getPrecioAnualUsd());
            item.put("precioMensualBob", plan.getPrecioMensualBob());
            item.put("precioAnualBob", plan.getPrecioAnualBob());
            item.put("maxUsuarios", plan.getMaxUsuarios());
            item.put("maxPoliticasActivas", plan.getMaxPoliticasActivas());
            item.put("maxTramitesMes", plan.getMaxTramitesMes());
            item.put("maxStorageBytes", plan.getMaxStorageBytes());
            item.put("features", plan.getFeatures());
            catalog.add(item);
        }
        return catalog;
    }

    public Map<String, Object> obtenerEstadoSuscripcion(String tenantId) {
        Tenant tenant = tenantRepo.findById(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant", "id", tenantId));

        List<HistorialSuscripcion> historial = historialRepo.findByTenantIdOrderByFechaDesc(tenantId);
        if (historial == null || historial.isEmpty()) {
            PlanSuscripcion planActual = tenant.getPlanEfectivo();
            String monedaActual = tenant.getMonedaPreferida() != null ? tenant.getMonedaPreferida() : "USD";
            String intervaloActual = tenant.getIntervaloFacturacion() != null ? tenant.getIntervaloFacturacion() : "MONTH";
            HistorialSuscripcion registroInicial = HistorialSuscripcion.builder()
                    .id(UUID.randomUUID().toString())
                    .tenantId(tenantId)
                    .stripeInvoiceId("INV-" + LocalDate.now().getYear() + "-INIT01")
                    .plan(planActual)
                    .intervalo(intervaloActual)
                    .moneda(monedaActual)
                    .monto(planActual.getPrecio(intervaloActual, monedaActual))
                    .estado(planActual == PlanSuscripcion.STARTER ? "TRIAL_START" : "PAID")
                    .tipoEvento("subscription.initialized")
                    .detalle("Alta inicial Plan " + planActual.getNombreComercial() + " (" + intervaloActual + " / " + monedaActual + ")")
                    .emailFacturacion(tenant.getEmailContacto())
                    .fecha(tenant.getCreadoEn() != null ? tenant.getCreadoEn() : Instant.now())
                    .build();
            HistorialSuscripcion saved = historialRepo.save(registroInicial);
            historial = List.of(saved != null ? saved : registroInicial);
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("tenant", DomainMapper.toDTO(tenant));
        response.put("uso", quotaService.obtenerResumenUso(tenantId));
        response.put("planes", obtenerCatalogoPlanes());
        response.put("historial", historial);
        response.put("stripeLiveMode", isLiveStripeConfigured());
        response.put("stripePublishableKey", stripePublishableKey != null ? stripePublishableKey : "");
        return response;
    }

    @Transactional
    public Map<String, Object> crearSesionCheckout(
            String tenantId,
            PlanSuscripcion plan,
            String intervalo,
            String moneda) {

        Tenant tenant = tenantRepo.findById(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant", "id", tenantId));

        String normInterval = "YEAR".equalsIgnoreCase(intervalo) || "ANUAL".equalsIgnoreCase(intervalo) ? "YEAR" : "MONTH";
        String normCurrency = "BOB".equalsIgnoreCase(moneda) || "BS".equalsIgnoreCase(moneda) ? "BOB" : "USD";

        // Cambio a plan STARTER (gratuito) directo sin pasarela de cobro
        if (plan == PlanSuscripcion.STARTER) {
            tenant.aplicarLimitesDePlan(PlanSuscripcion.STARTER);
            tenant.setEstadoSuscripcion(EstadoSuscripcion.ACTIVE);
            tenant.setIntervaloFacturacion(normInterval);
            tenant.setMonedaPreferida(normCurrency);
            tenant.setCancelarAlFinalizarPeriodo(false);
            tenant.setActualizadoEn(Instant.now());
            tenantRepo.save(tenant);

            return Map.of(
                    "simulated", true,
                    "directSwitch", true,
                    "plan", PlanSuscripcion.STARTER.name(),
                    "moneda", normCurrency,
                    "intervalo", normInterval,
                    "checkoutUrl", frontendUrl + "/admin?tab=suscripcion&status=success"
            );
        }

        if (!isLiveStripeConfigured()) {
            String simSessionId = "cs_sim_" + UUID.randomUUID().toString().replace("-", "").substring(0, 18);
            pendingSimulatedSessions.put(simSessionId, Map.of(
                    "tenantId", tenantId,
                    "plan", plan.name(),
                    "interval", normInterval,
                    "currency", normCurrency
            ));
            String redirectUrl = String.format(
                    "%s/admin?tab=suscripcion&session_id=%s&status=success&simulated=true",
                    frontendUrl, simSessionId);

            return Map.of(
                    "simulated", true,
                    "sessionId", simSessionId,
                    "plan", plan.name(),
                    "moneda", normCurrency,
                    "intervalo", normInterval,
                    "monto", plan.getPrecio(normInterval, normCurrency),
                    "checkoutUrl", redirectUrl
            );
        }

        try {
            Stripe.apiKey = stripeSecretKey;
            String customerId = asegurarStripeCustomer(tenant);
            long amountInCents = plan.getPrecioEnCentavos(normInterval, normCurrency);
            SessionCreateParams.LineItem.PriceData.Recurring.Interval stripeInterval =
                    "YEAR".equals(normInterval)
                            ? SessionCreateParams.LineItem.PriceData.Recurring.Interval.YEAR
                            : SessionCreateParams.LineItem.PriceData.Recurring.Interval.MONTH;

            SessionCreateParams params = SessionCreateParams.builder()
                    .addPaymentMethodType(SessionCreateParams.PaymentMethodType.CARD)
                    .setMode(SessionCreateParams.Mode.SUBSCRIPTION)
                    .setCustomer(customerId)
                    .setSuccessUrl(frontendUrl + "/admin?tab=suscripcion&session_id={CHECKOUT_SESSION_ID}&status=success")
                    .setCancelUrl(frontendUrl + "/admin?tab=suscripcion&status=canceled")
                    .putMetadata("tenantId", tenantId)
                    .putMetadata("plan", plan.name())
                    .putMetadata("interval", normInterval)
                    .putMetadata("currency", normCurrency)
                    .addLineItem(
                            SessionCreateParams.LineItem.builder()
                                    .setQuantity(1L)
                                    .setPriceData(
                                            SessionCreateParams.LineItem.PriceData.builder()
                                                    .setCurrency(normCurrency.toLowerCase())
                                                    .setUnitAmount(amountInCents)
                                                    .setRecurring(
                                                            SessionCreateParams.LineItem.PriceData.Recurring.builder()
                                                                    .setInterval(stripeInterval)
                                                                    .build())
                                                    .setProductData(
                                                            SessionCreateParams.LineItem.PriceData.ProductData.builder()
                                                                    .setName("BPM Inteligente — " + plan.getNombreComercial())
                                                                    .setDescription("Suscripción SaaS Multi-Tenant (" + normInterval + " / " + normCurrency + ")")
                                                                    .build())
                                                    .build())
                                    .build())
                    .build();

            Session session = Session.create(params);

            // Patrón D:\1erParcialSI2: registrar de inmediato la transacción PENDING con la URL de Checkout Stripe
            historialRepo.save(HistorialSuscripcion.builder()
                    .id(UUID.randomUUID().toString())
                    .tenantId(tenantId)
                    .stripeSessionId(session.getId())
                    .plan(plan)
                    .intervalo(normInterval)
                    .moneda(normCurrency)
                    .monto(plan.getPrecio(normInterval, normCurrency))
                    .estado("PENDING")
                    .tipoEvento("checkout.session.created")
                    .hostedInvoiceUrl(session.getUrl())
                    .emailFacturacion(tenant.getEmailContacto())
                    .detalle("Checkout Stripe iniciado — Plan " + plan.getNombreComercial() + " (" + normInterval + " / " + normCurrency + ")")
                    .build());

            return Map.of(
                    "simulated", false,
                    "sessionId", session.getId(),
                    "checkoutUrl", session.getUrl(),
                    "moneda", normCurrency,
                    "intervalo", normInterval
            );
        } catch (Exception e) {
            log.error("Error al crear sesión de Stripe Checkout: {}", e.getMessage(), e);
            throw new BusinessRuleException("No se pudo iniciar el checkout con Stripe: " + e.getMessage());
        }
    }

    @Transactional
    public Map<String, Object> verificarSesionCheckout(String tenantId, String sessionId) {
        return verificarSesionCheckout(tenantId, sessionId, null, null, null, null, null);
    }

    @Transactional
    public Map<String, Object> verificarSesionCheckout(
            String tenantId,
            String sessionId,
            String cardLast4,
            String cardBrand,
            String cardHolder,
            String nitFacturacion,
            String emailFacturacion) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new BusinessRuleException("El sessionId es obligatorio.");
        }

        // Idempotencia: saltar únicamente si esta sesión ya fue confirmada como PAID
        Optional<HistorialSuscripcion> existente = historialRepo.findByStripeSessionId(sessionId);
        if (existente.isPresent() && "PAID".equalsIgnoreCase(existente.get().getEstado())) {
            return obtenerEstadoSuscripcion(tenantId);
        }

        if (sessionId.startsWith("cs_sim_")) {
            Map<String, String> meta = pendingSimulatedSessions.remove(sessionId);
            if (meta == null) {
                throw new BusinessRuleException("Sesión de simulación no encontrada o ya consumida: " + sessionId);
            }
            String metaTenantId = meta.get("tenantId");
            if (!Objects.equals(tenantId, metaTenantId)) {
                throw new BusinessRuleException("La sesión no pertenece al Tenant actual.");
            }
            PlanSuscripcion plan = PlanSuscripcion.valueOf(meta.get("plan"));
            String interval = meta.get("interval");
            String currency = meta.get("currency");

            aplicarActivacionPlan(tenantId, plan, interval, currency, null, "sub_sim_" + sessionId, sessionId,
                    "evt_sim_" + sessionId, null, null, null, "PAID",
                    cardLast4, cardBrand, cardHolder, nitFacturacion, emailFacturacion);
            return obtenerEstadoSuscripcion(tenantId);
        }

        if (!isLiveStripeConfigured()) {
            throw new BusinessRuleException("Stripe no está configurado para verificar sesiones reales.");
        }

        try {
            Stripe.apiKey = stripeSecretKey;
            Session session = Session.retrieve(sessionId);
            if (!"paid".equalsIgnoreCase(session.getPaymentStatus()) && !"complete".equalsIgnoreCase(session.getStatus())) {
                throw new BusinessRuleException("La sesión de Stripe aún no está pagada. Estado: " + session.getPaymentStatus());
            }

            Map<String, String> md = session.getMetadata();
            String metaTenantId = md != null && md.containsKey("tenantId") ? md.get("tenantId") : tenantId;
            if (!Objects.equals(tenantId, metaTenantId)) {
                throw new BusinessRuleException("La sesión de Stripe pertenece a otro Tenant.");
            }

            PlanSuscripcion plan = PlanSuscripcion.valueOf(md.getOrDefault("plan", PlanSuscripcion.PRO.name()));
            String interval = md.getOrDefault("interval", "MONTH");
            String currency = md.getOrDefault("currency", "USD");

            String invId = session.getInvoice();
            String hostedUrl = null;
            String invoicePdf = null;
            if (invId != null && !invId.isBlank()) {
                try {
                    Invoice inv = Invoice.retrieve(invId);
                    if (inv.getNumber() != null && !inv.getNumber().isBlank()) {
                        invId = inv.getNumber();
                    }
                    hostedUrl = inv.getHostedInvoiceUrl();
                    invoicePdf = inv.getInvoicePdf();
                } catch (Exception invEx) {
                    log.warn("No se pudo recuperar detalle de Invoice {}: {}", invId, invEx.getMessage());
                }
            }

            aplicarActivacionPlan(
                    tenantId, plan, interval, currency,
                    session.getCustomer(), session.getSubscription(), sessionId,
                    "session_sync_" + sessionId, invId, hostedUrl, invoicePdf, "PAID",
                    cardLast4, cardBrand, cardHolder, nitFacturacion, emailFacturacion);

            return obtenerEstadoSuscripcion(tenantId);
        } catch (BusinessRuleException bre) {
            throw bre;
        } catch (Exception e) {
            throw new BusinessRuleException("Error verificando sesión de Stripe: " + e.getMessage());
        }
    }

    public Map<String, Object> crearPortalCliente(String tenantId) {
        Tenant tenant = tenantRepo.findById(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant", "id", tenantId));

        if (!isLiveStripeConfigured() || tenant.getStripeCustomerId() == null || tenant.getStripeCustomerId().isBlank()) {
            return Map.of(
                    "simulated", true,
                    "portalUrl", frontendUrl + "/admin?tab=suscripcion",
                    "mensaje", "Modo demo activo: administra planes, moneda y cancelación directamente desde esta pantalla."
            );
        }

        try {
            Stripe.apiKey = stripeSecretKey;
            com.stripe.param.billingportal.SessionCreateParams params =
                    com.stripe.param.billingportal.SessionCreateParams.builder()
                            .setCustomer(tenant.getStripeCustomerId())
                            .setReturnUrl(frontendUrl + "/admin?tab=suscripcion")
                            .build();
            com.stripe.model.billingportal.Session portalSession =
                    com.stripe.model.billingportal.Session.create(params);
            return Map.of("simulated", false, "portalUrl", portalSession.getUrl());
        } catch (Exception e) {
            throw new BusinessRuleException("Error abriendo Portal de Cliente Stripe: " + e.getMessage());
        }
    }

    @Transactional
    public Map<String, Object> actualizarCancelacionPeriodo(String tenantId, boolean cancelarAlFinalizar) {
        Tenant tenant = tenantRepo.findById(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant", "id", tenantId));

        if (isLiveStripeConfigured() && tenant.getStripeSubscriptionId() != null
                && !tenant.getStripeSubscriptionId().startsWith("sub_sim_")) {
            try {
                Stripe.apiKey = stripeSecretKey;
                Subscription sub = Subscription.retrieve(tenant.getStripeSubscriptionId());
                SubscriptionUpdateParams params = SubscriptionUpdateParams.builder()
                        .setCancelAtPeriodEnd(cancelarAlFinalizar)
                        .build();
                sub.update(params);
            } catch (Exception e) {
                throw new BusinessRuleException("No se pudo actualizar la suscripción en Stripe: " + e.getMessage());
            }
        }

        tenant.setCancelarAlFinalizarPeriodo(cancelarAlFinalizar);
        tenant.setActualizadoEn(Instant.now());
        tenantRepo.save(tenant);

        auditService.registrar(tenantId, "sistema", "Admin Suscripción",
                cancelarAlFinalizar ? "PROGRAMAR_CANCELACION" : "REACTIVAR_SUSCRIPCION",
                "Tenant", tenantId,
                "Plan " + tenant.getPlanEfectivo().name() + " — cancelarAlFinalizar=" + cancelarAlFinalizar);

        return obtenerEstadoSuscripcion(tenantId);
    }

    @Transactional
    public Map<String, Object> procesarWebhook(String payload, String sigHeader) {
        if (!isLiveStripeConfigured() || stripeWebhookSecret == null || stripeWebhookSecret.isBlank()) {
            return Map.of("received", true, "ignored", "Stripe webhook secret no configurado en entorno local.");
        }

        Event event;
        try {
            event = Webhook.constructEvent(payload, sigHeader, stripeWebhookSecret);
        } catch (Exception e) {
            throw new BusinessRuleException("Firma Stripe-Signature inválida: " + e.getMessage());
        }

        if (historialRepo.existsByStripeEventId(event.getId())) {
            return Map.of("received", true, "idempotentSkip", true, "eventId", event.getId());
        }

        EventDataObjectDeserializer deserializer = event.getDataObjectDeserializer();
        StripeObject stripeObject = deserializer.getObject().orElse(null);

        switch (event.getType()) {
            case "checkout.session.completed" -> {
                if (stripeObject instanceof Session session) {
                    Map<String, String> md = session.getMetadata() != null ? session.getMetadata() : Map.of();
                    String tenantId = md.get("tenantId");
                    if (tenantId != null) {
                        PlanSuscripcion plan = PlanSuscripcion.valueOf(md.getOrDefault("plan", "PRO"));
                        String interval = md.getOrDefault("interval", "MONTH");
                        String currency = md.getOrDefault("currency", "USD");
                        aplicarActivacionPlan(tenantId, plan, interval, currency,
                                session.getCustomer(), session.getSubscription(), session.getId(),
                                event.getId(), session.getInvoice(), null, null, "PAID",
                                null, null, null, null, null);
                    }
                }
            }
            case "invoice.paid" -> {
                if (stripeObject instanceof Invoice invoice) {
                    registrarEventoFacturaStripe(invoice, event.getId(), "PAID", EstadoSuscripcion.ACTIVE);
                }
            }
            case "invoice.payment_failed" -> {
                if (stripeObject instanceof Invoice invoice) {
                    registrarEventoFacturaStripe(invoice, event.getId(), "FAILED", EstadoSuscripcion.PAST_DUE);
                }
            }
            case "customer.subscription.deleted" -> {
                if (stripeObject instanceof Subscription sub) {
                    tenantRepo.findByStripeSubscriptionId(sub.getId()).ifPresent(tenant -> {
                        tenant.setEstadoSuscripcion(EstadoSuscripcion.CANCELED);
                        tenant.aplicarLimitesDePlan(PlanSuscripcion.STARTER);
                        tenant.setActualizadoEn(Instant.now());
                        tenantRepo.save(tenant);
                    });
                }
            }
            default -> log.debug("Evento Stripe no manejado: {}", event.getType());
        }

        return Map.of("received", true, "eventId", event.getId(), "type", event.getType());
    }

    private void registrarEventoFacturaStripe(Invoice invoice, String eventId, String estadoPago, EstadoSuscripcion nuevoEstadoTenant) {
        tenantRepo.findByStripeCustomerId(invoice.getCustomer()).ifPresent(tenant -> {
            tenant.setEstadoSuscripcion(nuevoEstadoTenant);
            tenant.setActualizadoEn(Instant.now());
            tenantRepo.save(tenant);

            double monto = invoice.getAmountPaid() != null ? invoice.getAmountPaid() / 100.0 : 0.0;
            String moneda = invoice.getCurrency() != null ? invoice.getCurrency().toUpperCase() : tenant.getMonedaPreferida();
            historialRepo.save(HistorialSuscripcion.builder()
                    .id(UUID.randomUUID().toString())
                    .tenantId(tenant.getId())
                    .stripeEventId(eventId)
                    .stripeInvoiceId(invoice.getId())
                    .plan(tenant.getPlanEfectivo())
                    .intervalo(tenant.getIntervaloFacturacion())
                    .moneda(moneda)
                    .monto(monto)
                    .estado(estadoPago)
                    .tipoEvento("invoice." + estadoPago.toLowerCase())
                    .hostedInvoiceUrl(invoice.getHostedInvoiceUrl())
                    .invoicePdf(invoice.getInvoicePdf())
                    .detalle("Factura Stripe " + invoice.getId())
                    .build());
        });
    }

    private void aplicarActivacionPlan(
            String tenantId,
            PlanSuscripcion plan,
            String interval,
            String currency,
            String customerId,
            String subscriptionId,
            String sessionId,
            String eventId,
            String invoiceId,
            String hostedUrl,
            String invoicePdf,
            String estadoPago,
            String cardLast4,
            String cardBrand,
            String cardHolder,
            String nitFacturacion,
            String emailFacturacion) {

        Tenant tenant = tenantRepo.findById(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant", "id", tenantId));

        tenant.aplicarLimitesDePlan(plan);
        tenant.setEstadoSuscripcion(EstadoSuscripcion.ACTIVE);
        tenant.setIntervaloFacturacion(interval);
        tenant.setMonedaPreferida(currency);
        if (customerId != null) tenant.setStripeCustomerId(customerId);
        if (subscriptionId != null) tenant.setStripeSubscriptionId(subscriptionId);
        tenant.setCancelarAlFinalizarPeriodo(false);
        tenant.setFechaFinPeriodoActual(
                Instant.now().plus("YEAR".equals(interval) ? 365L : 30L, ChronoUnit.DAYS));
        tenant.setActualizadoEn(Instant.now());
        tenantRepo.save(tenant);

        double monto = plan.getPrecio(interval, currency);
        String resolvedInvoiceId = (invoiceId != null && !invoiceId.isBlank())
                ? invoiceId
                : "INV-" + LocalDate.now().getYear() + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        String brandText = (cardBrand != null && !cardBrand.isBlank()) ? cardBrand + " " : "";
        String cardInfo = (cardLast4 != null && !cardLast4.isBlank())
                ? " — Tarjeta " + brandText + "•••• " + cardLast4
                : "";
        String nitInfo = (nitFacturacion != null && !nitFacturacion.isBlank())
                ? " · NIT/CI " + nitFacturacion
                : "";

        Optional<HistorialSuscripcion> existente = sessionId != null
                ? historialRepo.findByStripeSessionId(sessionId)
                : Optional.empty();
        String recordId = existente.map(HistorialSuscripcion::getId).orElseGet(() -> UUID.randomUUID().toString());

        HistorialSuscripcion historialGuardado = historialRepo.save(HistorialSuscripcion.builder()
                .id(recordId)
                .tenantId(tenantId)
                .stripeEventId(eventId)
                .stripeSessionId(sessionId)
                .stripeInvoiceId(resolvedInvoiceId)
                .plan(plan)
                .intervalo(interval)
                .moneda(currency)
                .monto(monto)
                .estado(estadoPago)
                .tipoEvento("checkout.session.completed")
                .hostedInvoiceUrl(hostedUrl)
                .invoicePdf(invoicePdf)
                .cardBrand(cardBrand)
                .cardLast4(cardLast4)
                .titularTarjeta(cardHolder)
                .nitFacturacion(nitFacturacion)
                .emailFacturacion(emailFacturacion != null && !emailFacturacion.isBlank() ? emailFacturacion : tenant.getEmailContacto())
                .detalle("Plan " + plan.getNombreComercial() + " (" + interval + " / " + currency + ")" + cardInfo + nitInfo)
                .fecha(Instant.now())
                .build());

        emailService.enviarConfirmacionSuscripcion(tenant, historialGuardado);

        auditService.registrar(tenantId, "sistema", "Stripe Billing",
                "ACTUALIZAR_SUSCRIPCION", "Tenant", tenantId,
                "Plan actualizado a " + plan.name() + " (" + interval + " - " + monto + " " + currency + ")" + cardInfo);
    }

    private String asegurarStripeCustomer(Tenant tenant) throws Exception {
        if (tenant.getStripeCustomerId() != null && !tenant.getStripeCustomerId().isBlank()) {
            return tenant.getStripeCustomerId();
        }
        CustomerCreateParams params = CustomerCreateParams.builder()
                .setName(tenant.getNombre())
                .setEmail(tenant.getEmailContacto())
                .putMetadata("tenantId", tenant.getId())
                .build();
        Customer customer = Customer.create(params);
        tenant.setStripeCustomerId(customer.getId());
        tenantRepo.save(tenant);
        return customer.getId();
    }
}
