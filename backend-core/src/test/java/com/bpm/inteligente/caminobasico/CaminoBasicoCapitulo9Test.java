package com.bpm.inteligente.caminobasico;

import com.bpm.inteligente.config.JwtService;
import com.bpm.inteligente.controller.AuthController;
import com.bpm.inteligente.domain.DocumentoVersionado;
import com.bpm.inteligente.domain.PoliticaNegocio;
import com.bpm.inteligente.domain.RegistroActividad;
import com.bpm.inteligente.domain.Tenant;
import com.bpm.inteligente.domain.Tramite;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.domain.enums.EstadoRegistro;
import com.bpm.inteligente.domain.enums.EstadoSuscripcion;
import com.bpm.inteligente.domain.enums.EstadoTramite;
import com.bpm.inteligente.domain.enums.PlanSuscripcion;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.dto.LoginRequest;
import com.bpm.inteligente.dto.UsuarioDTO;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.exception.ResourceNotFoundException;
import com.bpm.inteligente.repository.ClienteRepository;
import com.bpm.inteligente.repository.DepartamentoRepository;
import com.bpm.inteligente.repository.DocumentoVersionadoRepository;
import com.bpm.inteligente.repository.PoliticaNegocioRepository;
import com.bpm.inteligente.repository.RegistroActividadRepository;
import com.bpm.inteligente.repository.TenantRepository;
import com.bpm.inteligente.repository.TramiteRepository;
import com.bpm.inteligente.repository.UsuarioRepository;
import com.bpm.inteligente.service.AuditService;
import com.bpm.inteligente.service.ConditionEvaluatorService;
import com.bpm.inteligente.service.DocumentoService;
import com.bpm.inteligente.service.EmailNotificationService;
import com.bpm.inteligente.service.NotificationService;
import com.bpm.inteligente.service.PoliticaNegocioService;
import com.bpm.inteligente.service.SubscriptionQuotaService;
import com.bpm.inteligente.service.TramiteService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * CAPÍTULO 9 — Pruebas de Caja Blanca por el Método del Camino Básico (McCabe).
 * <p>
 * Cada prueba ejecuta exactamente UN camino independiente (C1..Cn) del grafo de flujo
 * documentado en el Capítulo 9 de la documentación de SmartFlow BPM.
 * Total de caminos verificados: 6 + 8 + 8 + 8 = 30.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Capítulo 9 · Camino Básico (McCabe) — SmartFlow BPM")
class CaminoBasicoCapitulo9Test {

    // =====================================================================================
    // 9.1 HU-13 · Iniciar sesión multi-tenant con JWT  (AuthController.login) · V(G) = 6
    // =====================================================================================
    @Nested
    @DisplayName("9.1 HU-13 Iniciar sesión multi-tenant (V(G)=6)")
    class HU13LoginMultiTenant {

        @Mock UsuarioRepository usuarioRepo;
        @Mock ClienteRepository clienteRepo;
        @Mock TenantRepository tenantRepo;
        @Mock AuditService auditService;
        @Mock AuthenticationManager authenticationManager;
        @Mock JwtService jwtService;
        @Mock PasswordEncoder passwordEncoder;
        @Mock EmailNotificationService emailService;
        @Mock TramiteRepository tramiteRepo;
        @Mock RegistroActividadRepository registroRepo;

        AuthController controller;

        @BeforeEach
        void setUp() {
            controller = new AuthController(usuarioRepo, clienteRepo, tenantRepo, auditService,
                    authenticationManager, jwtService, passwordEncoder, emailService, tramiteRepo, registroRepo);
            when(jwtService.generateToken(anyString(), anyMap())).thenReturn("jwt.token.firmado");
        }

        private Usuario usuario(boolean activo, String clienteId, RolUsuario rol) {
            return Usuario.builder().id("u-1").tenantId("tenant-cre").nombre("Admin").apellido("CRE")
                    .email("admin@cre.com").rol(rol).activo(activo).clienteId(clienteId).build();
        }

        @Test
        @DisplayName("C1: 1→2→13 · Credenciales inválidas → 401 BadCredentials")
        void c1_credencialesInvalidas() {
            when(authenticationManager.authenticate(any())).thenThrow(new BadCredentialsException("Bad credentials"));
            assertThrows(BadCredentialsException.class,
                    () -> controller.login(new LoginRequest("admin@cre.com", "claveErronea")));
            verify(usuarioRepo, never()).findByEmail(anyString());
        }

        @Test
        @DisplayName("C2: 1→3→4→13 · Usuario no existe en el repositorio")
        void c2_usuarioNoExiste() {
            when(usuarioRepo.findByEmail("fantasma@cre.com")).thenReturn(Optional.empty());
            BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                    () -> controller.login(new LoginRequest("fantasma@cre.com", "admin123")));
            assertTrue(ex.getMessage().contains("Credenciales inválidas"));
        }

        @Test
        @DisplayName("C3: 1→3→5→6→13 · Cuenta suspendida (activo=false)")
        void c3_cuentaSuspendida() {
            when(usuarioRepo.findByEmail("admin@cre.com")).thenReturn(Optional.of(usuario(false, null, RolUsuario.ADMINISTRADOR)));
            BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                    () -> controller.login(new LoginRequest("admin@cre.com", "admin123")));
            assertTrue(ex.getMessage().contains("suspendida"));
            verify(jwtService, never()).generateToken(anyString(), anyMap());
        }

        @Test
        @DisplayName("C4: 1→3→5→7→8→10→12→13 · Login exitoso (tenant existe, sin clienteId)")
        void c4_loginExitosoInterno() {
            when(usuarioRepo.findByEmail("admin@cre.com")).thenReturn(Optional.of(usuario(true, null, RolUsuario.ADMINISTRADOR)));
            when(tenantRepo.findById("tenant-cre")).thenReturn(Optional.of(Tenant.builder().id("tenant-cre").nombre("CRE R.L.").build()));
            UsuarioDTO dto = controller.login(new LoginRequest("admin@cre.com", "admin123"));
            assertEquals("CRE R.L.", dto.getTenantNombre());
            assertEquals("jwt.token.firmado", dto.getToken());
            ArgumentCaptor<Map<String, Object>> claims = ArgumentCaptor.forClass(Map.class);
            verify(jwtService).generateToken(eq("admin@cre.com"), claims.capture());
            assertFalse(claims.getValue().containsKey("clienteId"));
            assertEquals("tenant-cre", claims.getValue().get("tenantId"));
        }

        @Test
        @DisplayName("C5: 1→3→5→7→9→10→12→13 · Tenant no encontrado → 'Desconocido'")
        void c5_tenantDesconocido() {
            when(usuarioRepo.findByEmail("admin@cre.com")).thenReturn(Optional.of(usuario(true, null, RolUsuario.ADMINISTRADOR)));
            when(tenantRepo.findById("tenant-cre")).thenReturn(Optional.empty());
            UsuarioDTO dto = controller.login(new LoginRequest("admin@cre.com", "admin123"));
            assertEquals("Desconocido", dto.getTenantNombre());
            assertNotNull(dto.getToken());
        }

        @Test
        @DisplayName("C6: 1→3→5→7→8→10→11→12→13 · Cliente con claim clienteId en el JWT")
        void c6_loginClienteConClaim() {
            Usuario cliente = usuario(true, "cli-77", RolUsuario.CLIENTE);
            cliente.setEmail("diegogarcia@cre-client.com");
            when(usuarioRepo.findByEmail("diegogarcia@cre-client.com")).thenReturn(Optional.of(cliente));
            when(tenantRepo.findById("tenant-cre")).thenReturn(Optional.of(Tenant.builder().id("tenant-cre").nombre("CRE R.L.").build()));
            UsuarioDTO dto = controller.login(new LoginRequest("diegogarcia@cre-client.com", "password123"));
            assertEquals("cli-77", dto.getClienteId());
            ArgumentCaptor<Map<String, Object>> claims = ArgumentCaptor.forClass(Map.class);
            verify(jwtService).generateToken(eq("diegogarcia@cre-client.com"), claims.capture());
            assertEquals("cli-77", claims.getValue().get("clienteId"));
        }
    }

    // =====================================================================================
    // 9.2 HU-09 · Validar cuota de almacenamiento S3 (SubscriptionQuotaService.validarSubidaStorage) · V(G) = 8
    // =====================================================================================
    @Nested
    @DisplayName("9.2 HU-09 Validar cuota de almacenamiento AWS S3 (V(G)=8)")
    class HU09CuotaAlmacenamientoS3 {

        @Mock TenantRepository tenantRepo;
        @Mock UsuarioRepository usuarioRepo;
        @Mock PoliticaNegocioRepository politicaRepo;
        @Mock TramiteRepository tramiteRepo;
        @Mock DocumentoVersionadoRepository documentoRepo;

        SubscriptionQuotaService quota;
        static final long MB = 1024L * 1024L;

        @BeforeEach
        void setUp() {
            quota = new SubscriptionQuotaService(tenantRepo, usuarioRepo, politicaRepo, tramiteRepo, documentoRepo);
        }

        private void tenant(EstadoSuscripcion estado, Long limiteBytes) {
            Tenant t = Tenant.builder().id("tenant-cre").nombre("CRE R.L.")
                    .planSuscripcion(PlanSuscripcion.STARTER).estadoSuscripcion(estado)
                    .limiteStorageBytes(limiteBytes).build();
            when(tenantRepo.findById("tenant-cre")).thenReturn(Optional.of(t));
        }

        private void usados(long bytes) {
            DocumentoVersionado d = new DocumentoVersionado();
            d.setTamanoBytes(bytes);
            when(documentoRepo.findByTenantIdAndEstado("tenant-cre", "ACTIVO")).thenReturn(List.of(d));
        }

        @Test
        @DisplayName("C1: 1→4→12 · tenantId = null → sin control (retorno)")
        void c1_tenantNulo() {
            assertDoesNotThrow(() -> quota.validarSubidaStorage(null, 5 * MB));
            verifyNoInteractions(tenantRepo);
        }

        @Test
        @DisplayName("C2: 1→2→4→12 · tenantId en blanco → sin control (retorno)")
        void c2_tenantEnBlanco() {
            assertDoesNotThrow(() -> quota.validarSubidaStorage("   ", 5 * MB));
            verifyNoInteractions(tenantRepo);
        }

        @Test
        @DisplayName("C3: 1→2→3→4→12 · Tenant inexistente → sin control (retorno)")
        void c3_tenantInexistente() {
            when(tenantRepo.findById("tenant-x")).thenReturn(Optional.empty());
            assertDoesNotThrow(() -> quota.validarSubidaStorage("tenant-x", 5 * MB));
            verifyNoInteractions(documentoRepo);
        }

        @Test
        @DisplayName("C4: 1→2→3→5→7→12 · Suscripción CANCELED → bloqueo")
        void c4_suscripcionCancelada() {
            tenant(EstadoSuscripcion.CANCELED, 1024 * MB);
            BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                    () -> quota.validarSubidaStorage("tenant-cre", 5 * MB));
            assertTrue(ex.getMessage().contains("CANCELED"));
        }

        @Test
        @DisplayName("C5: 1→2→3→5→6→7→12 · Suscripción UNPAID → bloqueo")
        void c5_suscripcionImpaga() {
            tenant(EstadoSuscripcion.UNPAID, 1024 * MB);
            BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                    () -> quota.validarSubidaStorage("tenant-cre", 5 * MB));
            assertTrue(ex.getMessage().contains("UNPAID"));
        }

        @Test
        @DisplayName("C6: 1→2→3→5→6→8→11→12 · Plan ilimitado (límite = -1) → autorizado")
        void c6_planIlimitado() {
            tenant(EstadoSuscripcion.ACTIVE, -1L);
            assertDoesNotThrow(() -> quota.validarSubidaStorage("tenant-cre", 900 * MB));
            verifyNoInteractions(documentoRepo);
        }

        @Test
        @DisplayName("C7: 1→2→3→5→6→8→9→10→12 · 900 MB + 200 MB > 1 GB → excede cuota")
        void c7_excedeCuota() {
            tenant(EstadoSuscripcion.ACTIVE, 1024 * MB);
            usados(900 * MB);
            BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                    () -> quota.validarSubidaStorage("tenant-cre", 200 * MB));
            assertTrue(ex.getMessage().contains("almacenamiento S3 excedido"));
        }

        @Test
        @DisplayName("C8: 1→2→3→5→6→8→9→11→12 · 300 MB + 50 MB ≤ 1 GB → autorizado")
        void c8_dentroDeCuota() {
            tenant(EstadoSuscripcion.TRIALING, 1024 * MB);
            usados(300 * MB);
            assertDoesNotThrow(() -> quota.validarSubidaStorage("tenant-cre", 50 * MB));
        }
    }

    // =====================================================================================
    // 9.3 HU-04 · Evaluar condición de compuerta BPMN (ConditionEvaluatorService.evaluar) · V(G) = 8
    // =====================================================================================
    @Nested
    @DisplayName("9.3 HU-04 Evaluar condición de compuerta de decisión (V(G)=8)")
    class HU04CompuertaDecision {

        ConditionEvaluatorService evaluator;

        @BeforeEach
        void setUp() {
            evaluator = new ConditionEvaluatorService();
        }

        @Test
        @DisplayName("C1: 1→3→15 · condición = null → true (transición incondicional)")
        void c1_condicionNula() {
            assertTrue(evaluator.evaluar(null, Map.of("monto", 100)));
        }

        @Test
        @DisplayName("C2: 1→2→3→15 · condición en blanco → true")
        void c2_condicionEnBlanco() {
            assertTrue(evaluator.evaluar("   ", Map.of()));
        }

        @Test
        @DisplayName("C3: 1→2→4→6→15 · 'else' → false (rama por defecto)")
        void c3_ramaElse() {
            assertFalse(evaluator.evaluar("else", Map.of("monto", 100)));
        }

        @Test
        @DisplayName("C4: 1→2→4→5→6→15 · 'DEFAULT' → false (rama por defecto)")
        void c4_ramaDefault() {
            assertFalse(evaluator.evaluar("DEFAULT", Map.of("monto", 100)));
        }

        @Test
        @DisplayName("C5: 1→2→4→5→7→8→10→11→15 · Sintaxis inválida sin variables → excepción controlada → false")
        void c5_sintaxisInvalida() {
            assertFalse(evaluator.evaluar("monto >", new HashMap<>()));
        }

        @Test
        @DisplayName("C6: 1→2→4→5→7→8→9→8→10→12→13→15 · monto=7500 > 5000 → true")
        void c6_condicionVerdadera() {
            assertTrue(evaluator.evaluar("monto > 5000", Map.of("monto", "7500")));
        }

        @Test
        @DisplayName("C7: 1→2→4→5→7→8→9→8→10→12→14→15 · monto=3000 > 5000 → false")
        void c7_condicionFalsa() {
            assertFalse(evaluator.evaluar("monto > 5000", Map.of("monto", "3000")));
        }

        @Test
        @DisplayName("C8: 1→2→4→5→7→8→10→12→13→15 · Expresión constante '1 == 1' sin variables → true")
        void c8_expresionConstante() {
            assertTrue(evaluator.evaluar("1 == 1", new HashMap<>()));
        }
    }

    // =====================================================================================
    // 9.4 HU-03 · Cancelar trámite en curso (TramiteService.cancelar) · V(G) = 8
    // =====================================================================================
    @Nested
    @DisplayName("9.4 HU-03 Cancelar trámite en curso (V(G)=8)")
    class HU03CancelarTramite {

        @Mock TramiteRepository tramiteRepo;
        @Mock RegistroActividadRepository registroRepo;
        @Mock PoliticaNegocioService politicaService;
        @Mock DepartamentoRepository deptoRepo;
        @Mock UsuarioRepository usuarioRepo;
        @Mock ClienteRepository clienteRepo;
        @Mock NotificationService notificationService;
        @Mock SubscriptionQuotaService quotaService;
        @Mock DocumentoService documentoService;

        TramiteService service;

        @BeforeEach
        void setUp() {
            service = new TramiteService(tramiteRepo, registroRepo, politicaService, deptoRepo,
                    usuarioRepo, clienteRepo, notificationService, quotaService, documentoService);
            when(tramiteRepo.save(any(Tramite.class))).thenAnswer(inv -> inv.getArgument(0));
            when(politicaService.buscarPorId("pol-1"))
                    .thenReturn(PoliticaNegocio.builder().id("pol-1").nombre("Instalación de Medidor").build());
        }

        private Tramite tramite(EstadoTramite estado) {
            Tramite t = Tramite.builder().id("tr-1").politicaId("pol-1").tenantId("tenant-cre")
                    .codigoSeguimiento("IDM-48219").estado(estado).build();
            when(tramiteRepo.findById("tr-1")).thenReturn(Optional.of(t));
            return t;
        }

        private RegistroActividad registro(EstadoRegistro estado) {
            return RegistroActividad.builder().id("reg-1").tramiteId("tr-1").estado(estado).build();
        }

        @Test
        @DisplayName("C1: 1→2→14 · Trámite inexistente → 404 ResourceNotFound")
        void c1_tramiteInexistente() {
            when(tramiteRepo.findById("tr-404")).thenReturn(Optional.empty());
            assertThrows(ResourceNotFoundException.class, () -> service.cancelar("tr-404"));
        }

        @Test
        @DisplayName("C2: 1→3→5→14 · Trámite COMPLETADO → regla de negocio")
        void c2_tramiteCompletado() {
            tramite(EstadoTramite.COMPLETADO);
            BusinessRuleException ex = assertThrows(BusinessRuleException.class, () -> service.cancelar("tr-1"));
            assertTrue(ex.getMessage().contains("COMPLETADO"));
        }

        @Test
        @DisplayName("C3: 1→3→4→5→14 · Trámite ya CANCELADO → regla de negocio")
        void c3_tramiteYaCancelado() {
            tramite(EstadoTramite.CANCELADO);
            BusinessRuleException ex = assertThrows(BusinessRuleException.class, () -> service.cancelar("tr-1"));
            assertTrue(ex.getMessage().contains("CANCELADO"));
        }

        @Test
        @DisplayName("C4: 1→3→4→6→7→11→13→14 · Sin registros de actividad → cancelado y notificado")
        void c4_sinRegistros() {
            tramite(EstadoTramite.INICIADO);
            when(registroRepo.findByTramiteId("tr-1")).thenReturn(new ArrayList<>());
            Tramite r = service.cancelar("tr-1");
            assertEquals(EstadoTramite.CANCELADO, r.getEstado());
            assertNotNull(r.getFinalizadoEn());
            verify(notificationService).enviarNotificacionTramite(any(), eq("TRAMITE_CANCELADO"), anyString());
        }

        @Test
        @DisplayName("C5: 1→3→4→6→7→8→10→7→11→13→14 · Registro PENDIENTE → pasa a CANCELADO")
        void c5_registroPendiente() {
            tramite(EstadoTramite.EN_PROGRESO);
            RegistroActividad reg = registro(EstadoRegistro.PENDIENTE);
            when(registroRepo.findByTramiteId("tr-1")).thenReturn(List.of(reg));
            service.cancelar("tr-1");
            assertEquals(EstadoRegistro.CANCELADO, reg.getEstado());
            assertTrue(reg.getNotas().contains("Proceso Cancelado"));
            verify(registroRepo).save(reg);
        }

        @Test
        @DisplayName("C6: 1→3→4→6→7→8→9→10→7→11→13→14 · Registro EN_PROGRESO → pasa a CANCELADO")
        void c6_registroEnProgreso() {
            tramite(EstadoTramite.EN_PROGRESO);
            RegistroActividad reg = registro(EstadoRegistro.EN_PROGRESO);
            when(registroRepo.findByTramiteId("tr-1")).thenReturn(List.of(reg));
            service.cancelar("tr-1");
            assertEquals(EstadoRegistro.CANCELADO, reg.getEstado());
            assertNotNull(reg.getCompletadoEn());
        }

        @Test
        @DisplayName("C7: 1→3→4→6→7→8→9→7→11→13→14 · Registro HECHO → se conserva intacto")
        void c7_registroHecho() {
            tramite(EstadoTramite.EN_PROGRESO);
            RegistroActividad reg = registro(EstadoRegistro.HECHO);
            when(registroRepo.findByTramiteId("tr-1")).thenReturn(List.of(reg));
            Tramite r = service.cancelar("tr-1");
            assertEquals(EstadoRegistro.HECHO, reg.getEstado());
            assertEquals(EstadoTramite.CANCELADO, r.getEstado());
            verify(registroRepo, never()).save(any());
        }

        @Test
        @DisplayName("C8: 1→3→4→6→7→11→12→13→14 · Falla la notificación → se registra y el trámite queda CANCELADO")
        void c8_fallaNotificacion() {
            tramite(EstadoTramite.INICIADO);
            when(registroRepo.findByTramiteId("tr-1")).thenReturn(new ArrayList<>());
            when(politicaService.buscarPorId("pol-1")).thenThrow(new RuntimeException("Mongo timeout"));
            Tramite r = assertDoesNotThrow(() -> service.cancelar("tr-1"));
            assertEquals(EstadoTramite.CANCELADO, r.getEstado());
            verify(notificationService, never()).enviarNotificacionTramite(any(), anyString(), anyString());
        }
    }
}
