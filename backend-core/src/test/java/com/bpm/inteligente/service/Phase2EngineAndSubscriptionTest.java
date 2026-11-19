package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.*;
import com.bpm.inteligente.domain.enums.*;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class Phase2EngineAndSubscriptionTest {

    @Mock private TenantRepository tenantRepo;
    @Mock private UsuarioRepository usuarioRepo;
    @Mock private PoliticaNegocioRepository politicaRepo;
    @Mock private TramiteRepository tramiteRepo;
    @Mock private DocumentoVersionadoRepository documentoRepo;
    @Mock private HistorialSuscripcionRepository historialRepo;
    @Mock private AuditLogRepository auditLogRepo;
    @Mock private org.springframework.data.mongodb.core.MongoTemplate mongoTemplate;
    @Mock private AuditService auditService;
    @Mock private RegistroActividadRepository registroRepo;
    @Mock private PoliticaNegocioService politicaService;
    @Mock private DocumentoService documentoService;
    @Mock private NotificationService notificationService;
    @Mock private DocumentoBorradorRepository borradorRepo;
    @Mock private EmailNotificationService emailService;

    private ConditionEvaluatorService conditionEvaluator;
    private SubscriptionQuotaService quotaService;
    private StripeSubscriptionService stripeService;
    private RegistroActividadService registroService;

    @BeforeEach
    void setUp() {
        conditionEvaluator = new ConditionEvaluatorService();
        quotaService = new SubscriptionQuotaService(tenantRepo, usuarioRepo, politicaRepo, tramiteRepo, documentoRepo);
        stripeService = new StripeSubscriptionService(tenantRepo, historialRepo, quotaService, auditService, emailService);
        ReflectionTestUtils.setField(stripeService, "stripeSecretKey", "");
        ReflectionTestUtils.setField(stripeService, "frontendUrl", "http://localhost:4200");

        registroService = new RegistroActividadService(
                registroRepo, tramiteRepo, politicaService, usuarioRepo,
                documentoService, notificationService, conditionEvaluator, borradorRepo, auditService);
    }

    @Test
    void conditionEvaluatorEvaluatesNumericBooleanAndTextExpressions() {
        Map<String, Object> data = Map.of(
                "monto", "7500",
                "aprobado", true,
                "tipoCliente", "EMPRESA"
        );
        assertTrue(conditionEvaluator.evaluar("monto > 5000 && aprobado == true", data));
        assertTrue(conditionEvaluator.evaluar("tipoCliente == 'EMPRESA' AND monto >= 7500", data));
        assertFalse(conditionEvaluator.evaluar("monto < 1000", data));
        assertFalse(conditionEvaluator.evaluar("else", data));
    }

    @Test
    void stripeMultiCurrencyCheckoutUpdatesPlanAndEnforcesQuotasInUsdAndBob() {
        Tenant tenant = Tenant.builder()
                .id("t-1")
                .nombre("Empresa Test")
                .planSuscripcion(PlanSuscripcion.STARTER)
                .estadoSuscripcion(EstadoSuscripcion.TRIALING)
                .limiteUsuarios(5)
                .limitePoliticasActivas(3)
                .build();

        when(tenantRepo.findById("t-1")).thenReturn(Optional.of(tenant));
        when(tenantRepo.save(any(Tenant.class))).thenAnswer(inv -> inv.getArgument(0));
        when(historialRepo.findByTenantIdOrderByFechaDesc("t-1")).thenReturn(List.of());

        // 1. Starter con 5 usuarios activos bloquea el 6to
        List<Usuario> fiveUsers = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            fiveUsers.add(Usuario.builder().id("u-" + i).activo(true).rol(RolUsuario.FUNCIONARIO).build());
        }
        when(usuarioRepo.findByTenantId("t-1")).thenReturn(fiveUsers);
        assertThrows(BusinessRuleException.class, () -> quotaService.validarCreacionUsuario("t-1"));

        // 2. Checkout simulado en BOB (Bolivianos) para PRO Anual
        Map<String, Object> checkoutBob = stripeService.crearSesionCheckout("t-1", PlanSuscripcion.PRO, "YEAR", "BOB");
        assertEquals("BOB", checkoutBob.get("moneda"));
        assertEquals(3260.0, checkoutBob.get("monto"));
        String sessionId = (String) checkoutBob.get("sessionId");
        assertNotNull(sessionId);

        when(historialRepo.findByStripeSessionId(sessionId)).thenReturn(Optional.empty());
        stripeService.verificarSesionCheckout("t-1", sessionId);

        assertEquals(PlanSuscripcion.PRO, tenant.getPlanSuscripcion());
        assertEquals("BOB", tenant.getMonedaPreferida());
        assertEquals(50, tenant.getLimiteUsuariosEfectivo());
        assertDoesNotThrow(() -> quotaService.validarCreacionUsuario("t-1"));

        // 3. Checkout simulado en USD (Internacional) para ENTERPRISE Mensual
        Map<String, Object> checkoutUsd = stripeService.crearSesionCheckout("t-1", PlanSuscripcion.ENTERPRISE, "MONTH", "USD");
        assertEquals("USD", checkoutUsd.get("moneda"));
        assertEquals(149.0, checkoutUsd.get("monto"));
    }

    @Test
    void workflowEngineEvaluatesDecisionForkAndJoinConvergentBranches() {
        Actividad inicio = Actividad.builder().id("n-ini").nombre("Inicio").tipo(TipoActividad.INICIO).esInicial(true).build();
        Actividad decision = Actividad.builder().id("n-dec").nombre("Evaluar Monto").tipo(TipoActividad.DECISION).build();
        Actividad fork = Actividad.builder().id("n-fork").nombre("Paralelo").tipo(TipoActividad.FORK).build();
        Actividad ramaA = Actividad.builder().id("n-a").nombre("Revisión Legal").tipo(TipoActividad.TAREA).build();
        Actividad ramaB = Actividad.builder().id("n-b").nombre("Revisión Técnica").tipo(TipoActividad.TAREA).build();
        Actividad baja = Actividad.builder().id("n-low").nombre("Aprobación Express").tipo(TipoActividad.TAREA).build();
        Actividad join = Actividad.builder().id("n-join").nombre("Convergencia").tipo(TipoActividad.JOIN).build();
        Actividad fin = Actividad.builder().id("n-fin").nombre("Fin").tipo(TipoActividad.FIN).esFinal(true).build();

        PoliticaNegocio politica = PoliticaNegocio.builder()
                .id("pol-1")
                .tenantId("t-1")
                .nombre("Flujo Complejo")
                .calles(List.of(Calle.builder()
                        .id("c-1")
                        .departamentoId("dep-1")
                        .actividades(List.of(inicio, decision, fork, ramaA, ramaB, baja, join, fin))
                        .build()))
                .transiciones(List.of(
                        Transicion.builder().id("t1").origenId("n-ini").destinoId("n-dec").tipoRuta(TipoRuta.SECUENCIAL).build(),
                        Transicion.builder().id("t2").origenId("n-dec").destinoId("n-fork").tipoRuta(TipoRuta.CONDICIONAL).condicion("monto > 5000").prioridad(0).build(),
                        Transicion.builder().id("t3").origenId("n-dec").destinoId("n-low").tipoRuta(TipoRuta.CONDICIONAL).condicion("else").prioridad(1).build(),
                        Transicion.builder().id("t4").origenId("n-fork").destinoId("n-a").tipoRuta(TipoRuta.PARALELA).build(),
                        Transicion.builder().id("t5").origenId("n-fork").destinoId("n-b").tipoRuta(TipoRuta.PARALELA).build(),
                        Transicion.builder().id("t6").origenId("n-a").destinoId("n-join").tipoRuta(TipoRuta.SECUENCIAL).build(),
                        Transicion.builder().id("t7").origenId("n-b").destinoId("n-join").tipoRuta(TipoRuta.SECUENCIAL).build(),
                        Transicion.builder().id("t8").origenId("n-join").destinoId("n-fin").tipoRuta(TipoRuta.SECUENCIAL).build(),
                        Transicion.builder().id("t9").origenId("n-low").destinoId("n-fin").tipoRuta(TipoRuta.SECUENCIAL).build()
                ))
                .build();

        Tramite tramite = Tramite.builder()
                .id("tr-1").tenantId("t-1").politicaId("pol-1").estado(EstadoTramite.INICIADO).build();

        List<RegistroActividad> store = new ArrayList<>();
        RegistroActividad regIni = RegistroActividad.builder()
                .id("r-ini").tramiteId("tr-1").tenantId("t-1").actividadId("n-ini")
                .ejecutadoPor("Diego").estado(EstadoRegistro.EN_PROGRESO).build();
        store.add(regIni);

        when(registroRepo.findById(anyString())).thenAnswer(inv -> {
            String id = inv.getArgument(0);
            return store.stream().filter(r -> r.getId().equals(id)).findFirst();
        });
        when(registroRepo.findByTramiteId("tr-1")).thenAnswer(inv -> new ArrayList<>(store));
        when(registroRepo.save(any(RegistroActividad.class))).thenAnswer(inv -> {
            RegistroActividad r = inv.getArgument(0);
            store.removeIf(existing -> existing.getId().equals(r.getId()));
            store.add(r);
            return r;
        });
        when(tramiteRepo.findById("tr-1")).thenReturn(Optional.of(tramite));
        when(tramiteRepo.save(any(Tramite.class))).thenAnswer(inv -> inv.getArgument(0));
        when(politicaService.buscarPorId("pol-1")).thenReturn(politica);

        // Paso 1: Completar inicio con monto=9000 -> DECISION elige n-fork -> FORK crea n-a y n-b PENDIENTES (y NO n-low)
        registroService.completarTarea("r-ini", Map.of(), Map.of("monto", 9000), List.of(), "ok");

        assertTrue(store.stream().anyMatch(r -> r.getActividadId().equals("n-a") && r.getEstado() == EstadoRegistro.PENDIENTE));
        assertTrue(store.stream().anyMatch(r -> r.getActividadId().equals("n-b") && r.getEstado() == EstadoRegistro.PENDIENTE));
        assertFalse(store.stream().anyMatch(r -> r.getActividadId().equals("n-low")));

        // Paso 2: Completar ramaA mientras ramaB sigue PENDIENTE -> JOIN debe esperar y trámite sigue EN_PROGRESO
        RegistroActividad regA = store.stream().filter(r -> r.getActividadId().equals("n-a")).findFirst().orElseThrow();
        regA.setEstado(EstadoRegistro.EN_PROGRESO);
        regA.setEjecutadoPor("Legal");
        registroService.completarTarea(regA.getId(), Map.of(), Map.of(), List.of(), "legal ok");

        assertEquals(EstadoTramite.EN_PROGRESO, tramite.getEstado());
        assertFalse(store.stream().anyMatch(r -> r.getActividadId().equals("n-join") && r.getEstado() == EstadoRegistro.HECHO));

        // Paso 3: Completar ramaB -> JOIN converge y completa el trámite en FIN
        RegistroActividad regB = store.stream().filter(r -> r.getActividadId().equals("n-b")).findFirst().orElseThrow();
        regB.setEstado(EstadoRegistro.EN_PROGRESO);
        regB.setEjecutadoPor("Tecnico");
        registroService.completarTarea(regB.getId(), Map.of(), Map.of(), List.of(), "tec ok");

        assertTrue(store.stream().anyMatch(r -> r.getActividadId().equals("n-join") && r.getEstado() == EstadoRegistro.HECHO));
        assertEquals(EstadoTramite.COMPLETADO, tramite.getEstado());
    }

    @Test
    void auditHashChainVerifiesValidBlocksAndDetectsTampering() {
        AuditService realAudit = new AuditService(auditLogRepo, mongoTemplate);
        List<AuditLog> chain = new ArrayList<>();

        when(auditLogRepo.findFirstByTenantIdAndCurrentHashIsNotNullOrderBySequenceNumberDescTimestampDesc("t-chain"))
                .thenAnswer(inv -> chain.isEmpty() ? Optional.empty() : Optional.of(chain.get(chain.size() - 1)));
        when(auditLogRepo.save(any(AuditLog.class))).thenAnswer(inv -> {
            AuditLog log = inv.getArgument(0);
            chain.add(log);
            return log;
        });
        when(auditLogRepo.findByTenantIdAndCurrentHashIsNotNullOrderBySequenceNumberAsc("t-chain"))
                .thenAnswer(inv -> new ArrayList<>(chain));
        when(auditLogRepo.findByTenantIdOrderByTimestampDesc("t-chain"))
                .thenAnswer(inv -> new ArrayList<>(chain));

        realAudit.registrar("t-chain", "u-1", "Admin", "CREAR", "Politica", "p-1", "Paso 1");
        realAudit.registrar("t-chain", "u-1", "Admin", "ACTIVAR", "Politica", "p-1", "Paso 2");
        realAudit.registrar("t-chain", "u-2", "Func", "FIRMAR", "Tramite", "tr-1", "Paso 3");

        Map<String, Object> validRes = realAudit.verificarIntegridadCadena("t-chain");
        assertEquals(true, validRes.get("valid"));
        assertEquals(3, validRes.get("totalBlocks"));

        // Manipular bloque #2 y validar detección inmediata
        chain.get(1).setDetalle("ALTERADO_MALICIOSAMENTE");
        Map<String, Object> tamperedRes = realAudit.verificarIntegridadCadena("t-chain");
        assertEquals(false, tamperedRes.get("valid"));
        assertEquals(2L, tamperedRes.get("brokenAtSequence"));
    }

    @Test
    void electronicSignatureIsRequiredWhenConfiguredAndWebhookAutoExecutes() {
        Actividad firmaAct = Actividad.builder()
                .id("n-sign").nombre("Aprobación Gerencial").tipo(TipoActividad.TAREA)
                .requiereFirmaElectronica(true).build();
        Actividad webhookAct = Actividad.builder()
                .id("n-wh").nombre("Notificar ERP").tipo(TipoActividad.WEBHOOK)
                .webhookUrl("").build();
        Actividad fin = Actividad.builder()
                .id("n-fin").nombre("Fin").tipo(TipoActividad.FIN).esFinal(true).build();

        PoliticaNegocio politica = PoliticaNegocio.builder()
                .id("pol-2").tenantId("t-1").nombre("Flujo Firma")
                .calles(List.of(Calle.builder().id("c-1").departamentoId("dep-1")
                        .actividades(List.of(firmaAct, webhookAct, fin)).build()))
                .transiciones(List.of(
                        Transicion.builder().id("tr1").origenId("n-sign").destinoId("n-wh").tipoRuta(TipoRuta.SECUENCIAL).build(),
                        Transicion.builder().id("tr2").origenId("n-wh").destinoId("n-fin").tipoRuta(TipoRuta.SECUENCIAL).build()
                ))
                .build();

        Tramite tramite = Tramite.builder()
                .id("tr-2").tenantId("t-1").politicaId("pol-2").estado(EstadoTramite.EN_PROGRESO).build();

        List<RegistroActividad> store = new ArrayList<>();
        RegistroActividad regSign = RegistroActividad.builder()
                .id("r-sign").tramiteId("tr-2").tenantId("t-1").actividadId("n-sign")
                .actividadNombre("Aprobación Gerencial")
                .ejecutadoPor("Gerente").ejecutadoPorId("u-ger")
                .estado(EstadoRegistro.EN_PROGRESO).build();
        store.add(regSign);

        when(registroRepo.findById("r-sign")).thenReturn(Optional.of(regSign));
        when(registroRepo.findByTramiteId("tr-2")).thenAnswer(inv -> new ArrayList<>(store));
        when(registroRepo.save(any(RegistroActividad.class))).thenAnswer(inv -> {
            RegistroActividad r = inv.getArgument(0);
            store.removeIf(e -> e.getId().equals(r.getId()));
            store.add(r);
            return r;
        });
        when(tramiteRepo.findById("tr-2")).thenReturn(Optional.of(tramite));
        when(tramiteRepo.save(any(Tramite.class))).thenAnswer(inv -> inv.getArgument(0));
        when(politicaService.buscarPorId("pol-2")).thenReturn(politica);

        // Sin firma debe rechazar
        assertThrows(BusinessRuleException.class, () ->
                registroService.completarTarea("r-sign", Map.of(), Map.of(), List.of(), "ok", null, null));

        // Con firma debe calcular hashFirma, ejecutar WEBHOOK automático y completar trámite
        RegistroActividad completed = registroService.completarTarea(
                "r-sign", Map.of(), Map.of(), List.of(), "aprobado",
                "data:image/png;base64,iVBORw0KGgo=", "Gerente General");

        assertNotNull(completed.getHashFirma());
        assertEquals("Gerente General", completed.getFirmanteNombre());
        assertTrue(store.stream().anyMatch(r -> r.getActividadId().equals("n-wh") && r.getEstado() == EstadoRegistro.HECHO));
        assertEquals(EstadoTramite.COMPLETADO, tramite.getEstado());
    }
}
