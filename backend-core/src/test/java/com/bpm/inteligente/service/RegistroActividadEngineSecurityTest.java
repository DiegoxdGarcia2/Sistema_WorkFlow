package com.bpm.inteligente.service;

import com.bpm.inteligente.config.TenantContext;
import com.bpm.inteligente.domain.*;
import com.bpm.inteligente.domain.enums.*;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RegistroActividadEngineSecurityTest {

    @Mock private RegistroActividadRepository registroRepo;
    @Mock private TramiteRepository tramiteRepo;
    @Mock private PoliticaNegocioService politicaService;
    @Mock private UsuarioRepository usuarioRepo;
    @Mock private DocumentoService documentoService;
    @Mock private NotificationService notificationService;
    @Mock private DocumentoBorradorRepository borradorRepo;
    @Mock private AuditService auditService;

    private RegistroActividadService service;

    @BeforeEach
    void setUp() {
        service = new RegistroActividadService(
                registroRepo, tramiteRepo, politicaService, usuarioRepo,
                documentoService, notificationService, new ConditionEvaluatorService(), borradorRepo, auditService);
        TenantContext.clear();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void tomarTareaRejectsCrossTenantAndWrongDepartment() {
        TenantContext.setCurrentTenant("t-1");
        TenantContext.setCurrentUserId("u-func");

        Usuario func = Usuario.builder()
                .id("u-func").tenantId("t-1").nombre("Ana").rol(RolUsuario.FUNCIONARIO).departamentoId("dep-a")
                .build();
        RegistroActividad reg = RegistroActividad.builder()
                .id("reg-1").tramiteId("tr-1").tenantId("t-1").departamentoId("dep-b").estado(EstadoRegistro.PENDIENTE)
                .build();
        Tramite tr = Tramite.builder().id("tr-1").tenantId("t-1").estado(EstadoTramite.EN_PROGRESO).build();

        when(usuarioRepo.findById("u-func")).thenReturn(Optional.of(func));
        when(registroRepo.findById("reg-1")).thenReturn(Optional.of(reg));
        when(tramiteRepo.findById("tr-1")).thenReturn(Optional.of(tr));

        assertThrows(AccessDeniedException.class, () -> service.tomarTarea("reg-1", "u-func"));

        Usuario crossTenantUser = Usuario.builder()
                .id("u-other").tenantId("t-2").nombre("Eva").rol(RolUsuario.FUNCIONARIO)
                .build();
        TenantContext.setCurrentUserId("u-other");
        when(usuarioRepo.findById("u-other")).thenReturn(Optional.of(crossTenantUser));
        assertThrows(AccessDeniedException.class, () -> service.tomarTarea("reg-1", "u-other"));
    }

    @Test
    void completarTareaEnforcesOwnerAndRequiredFormAndDocs() {
        TenantContext.setCurrentTenant("t-1");
        TenantContext.setCurrentUserId("u-intruder");

        Usuario owner = Usuario.builder().id("u-owner").tenantId("t-1").rol(RolUsuario.FUNCIONARIO).departamentoId("dep-1").build();
        Usuario intruder = Usuario.builder().id("u-intruder").tenantId("t-1").rol(RolUsuario.FUNCIONARIO).departamentoId("dep-1").build();

        RegistroActividad reg = RegistroActividad.builder()
                .id("reg-2").tramiteId("tr-2").tenantId("t-1").politicaId("pol-1")
                .actividadId("act-1").actividadNombre("Revisar").departamentoId("dep-1")
                .estado(EstadoRegistro.EN_PROGRESO).ejecutadoPor("Owner").ejecutadoPorId("u-owner")
                .asignadoEn(Instant.now().minusSeconds(60))
                .build();
        Tramite tr = Tramite.builder().id("tr-2").tenantId("t-1").politicaId("pol-1").estado(EstadoTramite.EN_PROGRESO).build();

        Actividad act = Actividad.builder()
                .id("act-1").nombre("Revisar").tipo(TipoActividad.TAREA)
                .esquemaFormulario(Map.of("fields", List.of(
                        Map.of("key", "monto", "label", "Monto", "type", "number", "required", true)
                )))
                .documentosRequeridos(List.of("Informe Técnico"))
                .build();
        PoliticaNegocio pol = PoliticaNegocio.builder()
                .id("pol-1").tenantId("t-1")
                .calles(List.of(Calle.builder().id("c-1").departamentoId("dep-1").actividades(List.of(act)).build()))
                .transiciones(List.of())
                .build();

        when(registroRepo.findById("reg-2")).thenReturn(Optional.of(reg));
        when(tramiteRepo.findById("tr-2")).thenReturn(Optional.of(tr));
        when(usuarioRepo.findById("u-intruder")).thenReturn(Optional.of(intruder));
        assertThrows(AccessDeniedException.class, () ->
                service.completarTarea("reg-2", null, Map.of("monto", 100), List.of(), "nota"));

        TenantContext.setCurrentUserId("u-owner");
        when(usuarioRepo.findById("u-owner")).thenReturn(Optional.of(owner));
        when(politicaService.buscarPorId("pol-1")).thenReturn(pol);

        // Falta campo obligatorio "monto"
        assertThrows(BusinessRuleException.class, () ->
                service.completarTarea("reg-2", null, Map.of(), List.of(), "nota"));

        // Campo válido pero falta documento requerido
        assertThrows(BusinessRuleException.class, () ->
                service.completarTarea("reg-2", null, Map.of("monto", 250), List.of(), "nota"));
    }

    @Test
    void wavefrontBfsBlocksSsrfWebhookAndConvergesParallelForkJoinToFin() {
        Actividad task = Actividad.builder().id("n-task").nombre("Ingreso").tipo(TipoActividad.TAREA).esInicial(true).build();
        Actividad fork = Actividad.builder().id("n-fork").nombre("Split").tipo(TipoActividad.FORK).build();
        Actividad hookA = Actividad.builder()
                .id("n-hook-a").nombre("Webhook SSRF").tipo(TipoActividad.WEBHOOK)
                .webhookUrl("http://169.254.169.254/latest/meta-data/")
                .build();
        Actividad hookB = Actividad.builder()
                .id("n-hook-b").nombre("Webhook Vacío").tipo(TipoActividad.WEBHOOK)
                .webhookUrl("")
                .build();
        Actividad join = Actividad.builder().id("n-join").nombre("Convergencia").tipo(TipoActividad.JOIN).build();
        Actividad fin = Actividad.builder().id("n-fin").nombre("Fin").tipo(TipoActividad.FIN).esFinal(true).build();

        PoliticaNegocio politica = PoliticaNegocio.builder()
                .id("pol-fj").tenantId("t-1").nombre("ForkJoin")
                .calles(List.of(Calle.builder()
                        .id("c-1").departamentoId("dep-1")
                        .actividades(List.of(task, fork, hookA, hookB, join, fin))
                        .build()))
                .transiciones(List.of(
                        Transicion.builder().id("t1").origenId("n-task").destinoId("n-fork").prioridad(1).build(),
                        Transicion.builder().id("t2").origenId("n-fork").destinoId("n-hook-a").prioridad(1).build(),
                        Transicion.builder().id("t3").origenId("n-fork").destinoId("n-hook-b").prioridad(2).build(),
                        Transicion.builder().id("t4").origenId("n-hook-a").destinoId("n-join").prioridad(1).build(),
                        Transicion.builder().id("t5").origenId("n-hook-b").destinoId("n-join").prioridad(1).build(),
                        Transicion.builder().id("t6").origenId("n-join").destinoId("n-fin").prioridad(1).build()
                ))
                .build();

        Tramite tramite = Tramite.builder()
                .id("tr-fj").tenantId("t-1").politicaId("pol-fj").estado(EstadoTramite.EN_PROGRESO).clienteId("cli-1")
                .build();
        RegistroActividad regTask = RegistroActividad.builder()
                .id("reg-task").tramiteId("tr-fj").tenantId("t-1").politicaId("pol-fj")
                .actividadId("n-task").actividadNombre("Ingreso").departamentoId("dep-1")
                .estado(EstadoRegistro.EN_PROGRESO).ejecutadoPor("Carlos").ejecutadoPorId("u-1")
                .asignadoEn(Instant.now().minusSeconds(30))
                .build();

        List<RegistroActividad> saved = new ArrayList<>();
        when(registroRepo.findById("reg-task")).thenReturn(Optional.of(regTask));
        when(tramiteRepo.findById("tr-fj")).thenReturn(Optional.of(tramite));
        when(politicaService.buscarPorId("pol-fj")).thenReturn(politica);
        when(registroRepo.save(any(RegistroActividad.class))).thenAnswer(inv -> {
            RegistroActividad r = inv.getArgument(0);
            saved.removeIf(x -> Objects.equals(x.getId(), r.getId()));
            saved.add(r);
            return r;
        });
        when(registroRepo.findByTramiteId("tr-fj")).thenAnswer(inv -> new ArrayList<>(saved));
        when(tramiteRepo.save(any(Tramite.class))).thenAnswer(inv -> inv.getArgument(0));

        service.completarTarea("reg-task", Map.of(), Map.of("ok", true), List.of(), "Done");

        ArgumentCaptor<Tramite> trCaptor = ArgumentCaptor.forClass(Tramite.class);
        verify(tramiteRepo, atLeastOnce()).save(trCaptor.capture());
        assertEquals(EstadoTramite.COMPLETADO, tramitesLast(trCaptor).getEstado());

        Optional<RegistroActividad> ssrfHookRecord = saved.stream()
                .filter(r -> "n-hook-a".equals(r.getActividadId()))
                .findFirst();
        assertTrue(ssrfHookRecord.isPresent());
        assertTrue(ssrfHookRecord.get().isFallbackEjecutado());
        assertNotNull(ssrfHookRecord.get().getErrorDetalle());
        assertTrue(ssrfHookRecord.get().getErrorDetalle().contains("SSRF"));

        assertTrue(saved.stream().anyMatch(r -> "n-join".equals(r.getActividadId()) && r.getEstado() == EstadoRegistro.HECHO));
    }

    private Tramite tramitesLast(ArgumentCaptor<Tramite> captor) {
        List<Tramite> values = captor.getAllValues();
        return values.get(values.size() - 1);
    }

    @Test
    void recopilarDatosFormularioSortsChronologicallySoLatestWins() {
        RegistroActividad newer = RegistroActividad.builder()
                .id("r-new").tramiteId("tr-sort").completadoEn(Instant.parse("2026-05-02T12:00:00Z"))
                .datosFormulario(Map.of("aprobado", "SI", "monto", 500)).build();
        RegistroActividad older = RegistroActividad.builder()
                .id("r-old").tramiteId("tr-sort").completadoEn(Instant.parse("2026-05-01T12:00:00Z"))
                .datosFormulario(Map.of("aprobado", "NO", "observacion", "inicial")).build();
        // Return newest first from repo (unordered / reverse order)
        when(registroRepo.findByTramiteId("tr-sort")).thenReturn(List.of(newer, older));

        @SuppressWarnings("unchecked")
        Map<String, Object> merged = org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                service, "recopilarDatosFormularioTramite", "tr-sort", null);

        assertNotNull(merged);
        assertEquals("SI", merged.get("aprobado"));
        assertEquals(500, merged.get("monto"));
        assertEquals("inicial", merged.get("observacion"));
    }
}
