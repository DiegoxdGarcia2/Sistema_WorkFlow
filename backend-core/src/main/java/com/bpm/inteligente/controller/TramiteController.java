package com.bpm.inteligente.controller;

import com.bpm.inteligente.config.TenantContext;
import com.bpm.inteligente.domain.*;
import com.bpm.inteligente.domain.enums.EstadoTramite;
import com.bpm.inteligente.dto.DomainMapper;
import com.bpm.inteligente.dto.IniciarTramiteRequest;
import com.bpm.inteligente.dto.TrackingDTO;
import com.bpm.inteligente.dto.TramiteDTO;
import com.bpm.inteligente.security.TenantAccessGuard;
import com.bpm.inteligente.service.PoliticaNegocioService;
import com.bpm.inteligente.service.RegistroActividadService;
import com.bpm.inteligente.service.TramiteService;
import com.bpm.inteligente.service.SyncQueueProducer;
import com.bpm.inteligente.dto.SyncRequestDTO;
import com.bpm.inteligente.dto.SyncResponseDTO;
import com.bpm.inteligente.repository.DocumentoVersionadoRepository;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import java.time.Instant;
import java.util.List;

@Slf4j
@RestController
@RequestMapping("/api/tramites")
@RequiredArgsConstructor
public class TramiteController {

    private final TramiteService tramiteService;
    private final PoliticaNegocioService politicaService;
    private final RegistroActividadService registroService;
    private final SyncQueueProducer syncQueueProducer;
    private final com.bpm.inteligente.repository.UsuarioRepository usuarioRepo;
    private final DocumentoVersionadoRepository docRepository;

    @Autowired(required = false)
    private TenantAccessGuard tenantAccessGuard;

    @Autowired(required = false)
    @Qualifier("aiRestTemplate")
    private RestTemplate aiRestTemplate;

    @org.springframework.beans.factory.annotation.Value("${ai.microservice.url:http://localhost:8000}")
    private String aiMicroserviceUrl;

    @org.springframework.beans.factory.annotation.Value("${ai.microservice.secret:dev_secret_local_only}")
    private String aiApiSecret;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("isAuthenticated()")
    public TramiteDTO iniciar(@Valid @RequestBody IniciarTramiteRequest request) {
        PoliticaNegocio politica = politicaService.buscarPorId(request.getPoliticaId());
        if (tenantAccessGuard != null && politica != null) {
            tenantAccessGuard.requireTenantMatch(politica.getTenantId());
        }
        Tramite tramite = tramiteService.iniciar(
                request.getPoliticaId(),
                request.getUsuarioId(),
                request.getClienteId(),
                request.getDocumentoCliente(),
                request.getClienteNombre(),
                request.getArchivosIniciales()
        );
        return DomainMapper.toDTO(tramite, politica != null ? politica.getNombre() : "Trámite");
    }

    @PostMapping("/sync")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("isAuthenticated()")
    public SyncResponseDTO sincronizarOffline(@RequestBody List<@Valid SyncRequestDTO> requests) {
        if (requests == null || requests.isEmpty()) {
            return new SyncResponseDTO(0, "EMPTY");
        }
        String currentTenant = TenantContext.getCurrentTenant();
        for (SyncRequestDTO req : requests) {
            if (currentTenant != null && !currentTenant.isBlank()) {
                req.setTenantId(currentTenant);
            }
        }
        try {
            syncQueueProducer.enqueueAll(requests);
            return new SyncResponseDTO(requests.size(), "QUEUED");
        } catch (Exception ex) {
            int procesados = 0;
            for (SyncRequestDTO req : requests) {
                tramiteService.iniciarConOfflineId(
                        req.getPoliticaId(),
                        req.getUsuarioId(),
                        req.getClienteId(),
                        req.getDocumentoCliente(),
                        req.getClienteNombre(),
                        req.getOfflineId()
                );
                procesados++;
            }
            return new SyncResponseDTO(procesados, "SYNCED_DIRECT");
        }
    }

    @PostMapping("/ai-iniciar")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("isAuthenticated()")
    public com.bpm.inteligente.dto.ai.AiAssignResponse aiIniciar(@RequestBody com.bpm.inteligente.dto.ai.AiAssignRequest request) {
        String clienteId = com.bpm.inteligente.config.TenantContext.getCurrentClienteId();
        String tenantId = com.bpm.inteligente.config.TenantContext.getCurrentTenant();
        String userId = com.bpm.inteligente.config.TenantContext.getCurrentUserId();

        if (clienteId == null && userId != null && userId.endsWith("-usr")) {
            clienteId = userId.replace("-usr", "");
        }

        if (clienteId == null) {
            throw new com.bpm.inteligente.exception.BusinessRuleException("Solo los clientes pueden usar el auto-asignador de IA. (userId: " + userId + ")");
        }

        // 1. Obtener politicas activas
        List<PoliticaNegocio> activas = politicaService.listarActivasPorTenant(tenantId);
        if (activas.isEmpty()) {
            return com.bpm.inteligente.dto.ai.AiAssignResponse.builder()
                    .success(false)
                    .message("No hay trámites disponibles en esta empresa.")
                    .build();
        }

        // 2. Mapear a DTO para Python
        List<com.bpm.inteligente.dto.ai.AiToPythonRequest.WorkflowInfo> workflows = activas.stream()
                .map(p -> com.bpm.inteligente.dto.ai.AiToPythonRequest.WorkflowInfo.builder()
                        .id(p.getId())
                        .nombre(p.getNombre())
                        .descripcion(p.getDescripcion() != null ? p.getDescripcion() : "Sin descripción")
                        .build())
                .toList();

        com.bpm.inteligente.dto.ai.AiToPythonRequest pythonReq = com.bpm.inteligente.dto.ai.AiToPythonRequest.builder()
                .prompt(request.getPrompt())
                .available_workflows(workflows)
                .build();

        // 3. Llamar a Python
        RestTemplate rt = aiRestTemplate != null ? aiRestTemplate : new RestTemplate();
        String aiBase = (aiMicroserviceUrl != null && !aiMicroserviceUrl.isBlank())
                ? aiMicroserviceUrl.replaceAll("/+$", "")
                : "http://localhost:8000";
        String pythonUrl = aiBase + "/api/ai/forms/assign-workflow";
        com.bpm.inteligente.dto.ai.AiFromPythonResponse pyRes;
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-API-Secret", aiApiSecret != null ? aiApiSecret : "dev_secret_local_only");
            pyRes = rt.postForObject(pythonUrl, new HttpEntity<>(pythonReq, headers), com.bpm.inteligente.dto.ai.AiFromPythonResponse.class);
        } catch (Exception e) {
            log.warn("Error llamando a Python AI assign: {}", e.getMessage());
            throw new com.bpm.inteligente.exception.BusinessRuleException("El servicio de IA no está disponible temporalmente.");
        }

        if (pyRes == null || pyRes.getAssigned_politica_id() == null) {
            return com.bpm.inteligente.dto.ai.AiAssignResponse.builder()
                    .success(false)
                    .message(pyRes != null && pyRes.getReason() != null ? pyRes.getReason() : "La IA no pudo encontrar un trámite adecuado para tu solicitud.")
                    .build();
        }

        // 4. Validar Anti-Spam: Solo bloquear si está EN_PROGRESO o INICIADO
        String politicaId = pyRes.getAssigned_politica_id();
        PoliticaNegocio politica;
        try {
            politica = politicaService.buscarPorId(politicaId);
        } catch (Exception e) {
            return com.bpm.inteligente.dto.ai.AiAssignResponse.builder()
                    .success(false)
                    .message("La IA seleccionó un trámite que ya no está disponible.")
                    .build();
        }

        List<Tramite> misTramites = tramiteService.buscarPorClienteId(clienteId);
        boolean yaEnProceso = misTramites.stream()
                .anyMatch(t -> t.getPoliticaId().equals(politicaId) && 
                              (t.getEstado() == EstadoTramite.EN_PROGRESO || t.getEstado() == EstadoTramite.INICIADO));

        if (yaEnProceso) {
            return com.bpm.inteligente.dto.ai.AiAssignResponse.builder()
                    .success(false)
                    .message("Ya tienes un trámite '" + politica.getNombre() + "' en progreso. Debes esperar a que finalice antes de solicitar otro.")
                    .build();
        }

        boolean tienePrerrequisitos = politica.getRequisitosIniciales() != null && !politica.getRequisitosIniciales().isEmpty();

        if (tienePrerrequisitos) {
            return com.bpm.inteligente.dto.ai.AiAssignResponse.builder()
                    .success(true)
                    .politicaId(politicaId)
                    .politicaNombre(politica.getNombre())
                    .tienePrerrequisitos(true)
                    .requisitosIniciales(politica.getRequisitosIniciales())
                    .message("He detectado que necesitas el trámite '" + politica.getNombre() + "'. Para poder iniciarlo, por favor sube los documentos requeridos: " + String.join(", ", politica.getRequisitosIniciales()))
                    .build();
        }

        // 5. Iniciar Tramite
        com.bpm.inteligente.domain.Usuario usuario = usuarioRepo.findById(userId)
                .orElseThrow(() -> new com.bpm.inteligente.exception.ResourceNotFoundException("Usuario", "id", userId));
                
        Tramite tramite = tramiteService.iniciar(
                politicaId, 
                userId,
                clienteId,
                clienteId,
                usuario.getNombre() + " " + (usuario.getApellido() != null ? usuario.getApellido() : "")
        );

        return com.bpm.inteligente.dto.ai.AiAssignResponse.builder()
                .success(true)
                .tramiteId(tramite.getId())
                .politicaId(politicaId)
                .politicaNombre(politica.getNombre())
                .tienePrerrequisitos(false)
                .message(pyRes.getReason() != null ? pyRes.getReason() : "Trámite asignado e iniciado correctamente.")
                .build();
    }


    @PostMapping("/{id}/cancelar")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'FUNCIONARIO')")
    public TramiteDTO cancelar(@PathVariable("id") String id) {
        log.info("Recibida solicitud de cancelación para trámite: {}", id);
        if (id == null || id.isEmpty()) {
            throw new IllegalArgumentException("El ID del trámite no puede ser nulo o vacío");
        }
        Tramite existing = tramiteService.buscarPorId(id);
        if (tenantAccessGuard != null && existing != null) {
            tenantAccessGuard.requireTenantMatch(existing.getTenantId());
        }
        Tramite tramite = tramiteService.cancelar(id);

        String nombrePolitica = "Trámite desconocido";
        try {
            PoliticaNegocio politica = politicaService.buscarPorId(tramite.getPoliticaId());
            if (politica != null) nombrePolitica = politica.getNombre();
        } catch (Exception e) {
            log.warn("No se pudo obtener el nombre de la política al cancelar: {}", e.getMessage());
        }

        log.info("Trámite {} cancelado exitosamente.", id);
        return DomainMapper.toDTO(tramite, nombrePolitica);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public TramiteDTO buscarPorId(@PathVariable String id) {
        Tramite tramite = tramiteService.buscarPorId(id);
        if (tenantAccessGuard != null && tramite != null) {
            tenantAccessGuard.requireTenantMatch(tramite.getTenantId());
        }
        String nombrePolitica = "Trámite Huérfano";
        try {
            PoliticaNegocio politica = politicaService.buscarPorId(tramite.getPoliticaId());
            nombrePolitica = politica.getNombre();
        } catch (Exception ignored) {}
        return DomainMapper.toDTO(tramite, nombrePolitica);
    }

    @GetMapping("/tenant/{tenantId}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public List<TramiteDTO> listarPorTenantYEstado(
            @PathVariable String tenantId,
            @RequestParam(defaultValue = "EN_PROGRESO") EstadoTramite estado,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            HttpServletResponse response) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        List<Tramite> all = tramiteService.listarPorTenantYEstado(tenantId, estado);
        List<Tramite> slice = paginateList(all, page, size, response);
        return slice.stream()
                .map(t -> {
                    String nombreP = "Trámite Huérfano";
                    try {
                        PoliticaNegocio p = politicaService.buscarPorId(t.getPoliticaId());
                        nombreP = p.getNombre();
                    } catch (Exception ignored) {}
                    return DomainMapper.toDTO(t, nombreP);
                })
                .toList();
    }

    @GetMapping("/monitor/tenant/{tenantId}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public List<com.bpm.inteligente.dto.MonitorTramiteDTO> monitor(
            @PathVariable String tenantId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            HttpServletResponse response) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        return paginateList(tramiteService.obtenerMonitorTramites(tenantId), page, size, response);
    }

    @GetMapping("/historial/tenant/{tenantId}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public List<com.bpm.inteligente.dto.MonitorTramiteDTO> historial(
            @PathVariable String tenantId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            HttpServletResponse response) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        return paginateList(tramiteService.obtenerHistorialTramites(tenantId), page, size, response);
    }

    private <T> List<T> paginateList(List<T> all, Integer page, Integer size, HttpServletResponse response) {
        if (page == null && size == null) return all;
        int p = Math.max(0, page != null ? page : 0);
        int s = Math.max(1, Math.min(200, size != null ? size : 50));
        int total = all.size();
        int from = Math.min(p * s, total);
        int to = Math.min(from + s, total);
        if (response != null) {
            response.setHeader("X-Total-Count", String.valueOf(total));
            response.setHeader("X-Total-Pages", String.valueOf((int) Math.ceil(total / (double) s)));
            response.setHeader("X-Page", String.valueOf(p));
            response.setHeader("X-Page-Size", String.valueOf(s));
        }
        return all.subList(from, to);
    }

    /**
     * Portal del Cliente: Obtiene todos los trámites asociados al cliente autenticado.
     * Requiere ROL_CLIENTE.
     */
    @GetMapping("/mis-tramites")
    @PreAuthorize("isAuthenticated()")
    public List<TrackingDTO> misTramites() {
        String clienteId = com.bpm.inteligente.config.TenantContext.getCurrentClienteId();
        String userId = com.bpm.inteligente.config.TenantContext.getCurrentUserId();
        
        if (clienteId == null && userId != null && userId.endsWith("-usr")) {
            clienteId = userId.replace("-usr", "");
        }

        if (clienteId == null) {
            throw new com.bpm.inteligente.exception.BusinessRuleException("No se encontró ID de cliente en la sesión. (userId: " + userId + ")");
        }
        
        return tramiteService.buscarPorClienteId(clienteId).stream()
                .map(this::toTrackingDTO)
                .toList();
    }

    // ══════════════════════════════════════════════════════════════
    // ENDPOINT PÚBLICO: Portal del Cliente — Tracking de Trámites
    // ══════════════════════════════════════════════════════════════

    /**
     * Devuelve el trámite con sus registros de actividad ordenados
     * cronológicamente para la vista de línea de tiempo del cliente.
     * Endpoint público (sin autenticación requerida).
     */
    @GetMapping("/{id}/tracking")
    public TrackingDTO tracking(@PathVariable String id) {
        Tramite tramite = tramiteService.buscarPorId(id);
        return toTrackingDTO(tramite);
    }

    /**
     * Busca trámites por código de seguimiento, CI, nombre o correo electrónico del cliente.
     * Retorna una lista de TrackingDTO con la información completa.
     */
    @GetMapping("/tracking/buscar")
    public List<TrackingDTO> buscarTracking(@RequestParam String q) {
        if (q == null || q.trim().isEmpty()) {
            return List.of();
        }
        String escaped = q.trim().replaceAll("[^a-zA-Z0-9áéíóúñÁÉÍÓÚÑ @._-]", "");
        return tramiteService.buscarTrackingPorTermino(escaped).stream()
                .map(this::toTrackingDTO)
                .toList();
    }

    // ── Helpers privados ──────────────────────────────────────────

    private TrackingDTO toTrackingDTO(Tramite tramite) {
        PoliticaNegocio politica = null;
        if (tramite.getPoliticaId() != null && !tramite.getPoliticaId().startsWith("SMARTFLOW-CRM:")) {
            try {
                politica = politicaService.buscarPorId(tramite.getPoliticaId());
            } catch (Exception e) {
                System.err.println("Trámite huérfano detectado en tracking: " + tramite.getId());
            }
        }

        String nombrePolitica = resolverTituloPoliticaOTicket(tramite, politica);
        TramiteDTO tramiteDTO = DomainMapper.toDTO(tramite, nombrePolitica);
        List<RegistroActividad> registros = registroService.listarPorTramite(tramite.getId());

        final PoliticaNegocio politicaFinal = politica;
        List<TrackingDTO.PasoTimeline> timeline = registros.stream()
                .sorted((a, b) -> {
                    Instant t1 = a.getAsignadoEn() != null ? a.getAsignadoEn() : Instant.MIN;
                    Instant t2 = b.getAsignadoEn() != null ? b.getAsignadoEn() : Instant.MIN;
                    return t1.compareTo(t2);
                })
                .map(r -> {
                    String actNombre = (politicaFinal != null)
                            ? resolverNombreActividad(politicaFinal, r.getActividadId())
                            : ((r.getActividadNombre() != null && !r.getActividadNombre().isBlank())
                                    ? r.getActividadNombre() : "Actividad Registrada");
                    String calleNombre = (politicaFinal != null)
                            ? resolverCalleDeActividad(politicaFinal, r.getActividadId())
                            : ((r.getDepartamentoId() != null && !r.getDepartamentoId().isBlank())
                                    ? r.getDepartamentoId() : "SmartFlow Technologies S.R.L.");

                    return TrackingDTO.PasoTimeline.builder()
                            .registroId(r.getId())
                            .actividadNombre(actNombre)
                            .calleNombre(calleNombre)
                            .estado(r.getEstado().name())
                            .ejecutadoPor(r.getEjecutadoPor())
                            .notas(r.getNotas())
                            .asignadoEn(r.getAsignadoEn() != null ? r.getAsignadoEn().toString() : null)
                            .completadoEn(r.getCompletadoEn() != null ? r.getCompletadoEn().toString() : null)
                            .datosFormulario(r.getDatosFormulario())
                            .esquemaFormulario(r.getEsquemaFormulario())
                            .archivos(r.getArchivos())
                            .build();
                })
                .toList();

        return TrackingDTO.builder()
                .tramite(tramiteDTO)
                .timeline(timeline)
                .build();
    }

    private String resolverTituloPoliticaOTicket(Tramite tramite, PoliticaNegocio politica) {
        if (politica != null) return politica.getNombre();
        if (tramite.getPoliticaId() != null && tramite.getPoliticaId().startsWith("SMARTFLOW-CRM:")) {
            return tramite.getPoliticaId().substring("SMARTFLOW-CRM:".length());
        }
        return "Trámite Huérfano (Política eliminada)";
    }

    private String resolverNombreActividad(PoliticaNegocio politica, String actividadId) {
        return politica.getCalles().stream()
                .flatMap(c -> c.getActividades().stream())
                .filter(a -> a.getId().equals(actividadId))
                .findFirst()
                .map(Actividad::getNombre)
                .orElse("Actividad desconocida");
    }

    private String resolverCalleDeActividad(PoliticaNegocio politica, String actividadId) {
        return politica.getCalles().stream()
                .filter(c -> c.getActividades().stream().anyMatch(a -> a.getId().equals(actividadId)))
                .findFirst()
                .map(Calle::getNombre)
                .orElse("Departamento desconocido");
    }

    @GetMapping("/{tramiteId}/prerequisitos")
    public ResponseEntity<PrerequisitosResponse> getPrerequisitos(@PathVariable String tramiteId) {
        Tramite tramite = tramiteService.buscarPorId(tramiteId);
        PoliticaNegocio politica = politicaService.buscarPorId(tramite.getPoliticaId());

        // Requisitos iniciales de la política
        List<String> requisitosIniciales = politica.getRequisitosIniciales();

        // Documentos requeridos por la actividad actual (paso activo)
        List<String> documentosRequeridos = new java.util.ArrayList<>();
        List<RegistroActividad> registros = registroService.listarPorTramite(tramiteId);
        
        // El paso activo suele ser el que está en PENDIENTE o EN_PROGRESO
        RegistroActividad pasoActivo = registros.stream()
                .filter(r -> r.getEstado() == com.bpm.inteligente.domain.enums.EstadoRegistro.PENDIENTE || 
                             r.getEstado() == com.bpm.inteligente.domain.enums.EstadoRegistro.EN_PROGRESO)
                .findFirst()
                .orElse(null);

        String pasoActivoNombre = null;
        if (pasoActivo != null) {
            pasoActivoNombre = pasoActivo.getActividadNombre();
            // Buscar la actividad correspondiente en la política para obtener sus documentosRequeridos
            Actividad actividad = resolverActividad(politica, pasoActivo.getActividadId());
            if (actividad != null && actividad.getDocumentosRequeridos() != null) {
                documentosRequeridos.addAll(actividad.getDocumentosRequeridos());
            }
        }

        // Obtener archivos ya subidos para este trámite
        List<ArchivoDetalle> archivosSubidos = new java.util.ArrayList<>();
        
        // 1. De DocumentoVersionado
        List<DocumentoVersionado> documentos = docRepository.findByTramiteId(tramiteId);
        for (DocumentoVersionado doc : documentos) {
            if (doc.getHistorial() != null && !doc.getHistorial().isEmpty()) {
                DocumentoVersionado.Revision ultimaRevision = doc.getHistorial().get(doc.getHistorial().size() - 1);
                archivosSubidos.add(new ArchivoDetalle(
                        doc.getNombreOriginal(),
                        ultimaRevision.getS3Key(),
                        "/api/archivos/download/" + ultimaRevision.getS3Key()
                ));
            }
        }

        // 2. De RegistroActividad (por si se subieron directamente allí en formularios/adjuntos)
        for (RegistroActividad reg : registros) {
            if (reg.getArchivos() != null) {
                for (RegistroActividad.ArchivoInfo arch : reg.getArchivos()) {
                    boolean yaExiste = archivosSubidos.stream().anyMatch(a -> a.getNombre().equals(arch.getNombre()));
                    if (!yaExiste) {
                        archivosSubidos.add(new ArchivoDetalle(
                                arch.getNombre(),
                                arch.getId(),
                                "/api/archivos/download/" + arch.getId()
                        ));
                    }
                }
            }
        }

        PrerequisitosResponse response = PrerequisitosResponse.builder()
                .tramiteId(tramiteId)
                .requisitosIniciales(requisitosIniciales)
                .pasoActivo(pasoActivoNombre)
                .documentosRequeridosPaso(documentosRequeridos)
                .archivosSubidos(archivosSubidos)
                .build();

        return ResponseEntity.ok(response);
    }

    private Actividad resolverActividad(PoliticaNegocio p, String actId) {
        if (p.getCalles() == null) return null;
        return p.getCalles().stream()
                .flatMap(c -> c.getActividades().stream())
                .filter(a -> actId != null && actId.equals(a.getId()))
                .findFirst()
                .orElse(null);
    }

    @GetMapping("/verify-document/{hashOrId}")
    public ResponseEntity<java.util.Map<String, Object>> verifyDocument(@PathVariable String hashOrId) {
        String key = hashOrId != null ? hashOrId.trim() : "";
        if (key.isEmpty()) {
            return ResponseEntity.badRequest().body(java.util.Map.of("valid", false, "mensaje", "Código o hash vacío."));
        }

        DocumentoVersionado matchedDoc = null;
        DocumentoVersionado.Revision matchedRev = null;

        java.util.Optional<DocumentoVersionado> byId = docRepository.findById(key);
        if (byId.isPresent() && byId.get().getHistorial() != null && !byId.get().getHistorial().isEmpty()) {
            matchedDoc = byId.get();
            matchedRev = matchedDoc.getHistorial().get(matchedDoc.getHistorial().size() - 1);
        } else {
            java.util.Optional<DocumentoVersionado> byHash = docRepository.findFirstByHistorialSha256Hash(key);
            if (byHash.isEmpty()) {
                byHash = docRepository.findFirstByHistorialSha256Hash(key.toLowerCase(java.util.Locale.ROOT));
            }
            if (byHash.isPresent() && byHash.get().getHistorial() != null) {
                matchedDoc = byHash.get();
                for (DocumentoVersionado.Revision rev : matchedDoc.getHistorial()) {
                    if (rev.getSha256Hash() != null && rev.getSha256Hash().equalsIgnoreCase(key)) {
                        matchedRev = rev;
                        break;
                    }
                }
            }
        }

        if (matchedDoc == null || matchedRev == null) {
            return ResponseEntity.ok(java.util.Map.of(
                    "valid", false,
                    "query", key,
                    "mensaje", "No se encontró ningún documento oficial emitido con ese sello SHA-256 o identificador."
            ));
        }

        String codigoSeg = null;
        String clienteNombre = null;
        java.util.List<java.util.Map<String, Object>> firmantes = new java.util.ArrayList<>();
        try {
            Tramite tramite = tramiteService.buscarPorId(matchedDoc.getTramiteId());
            if (tramite != null) {
                codigoSeg = tramite.getCodigoSeguimiento();
                clienteNombre = tramite.getClienteNombre();
            }
            for (RegistroActividad reg : registroService.listarPorTramite(matchedDoc.getTramiteId())) {
                if (reg.getHashFirma() != null && !reg.getHashFirma().isBlank()) {
                    firmantes.add(java.util.Map.of(
                            "nombre", reg.getFirmanteNombre() != null ? reg.getFirmanteNombre() : "Funcionario",
                            "actividad", reg.getActividadNombre() != null ? reg.getActividadNombre() : "",
                            "fecha", reg.getFirmadoEn() != null ? reg.getFirmadoEn().toString() : "",
                            "hashFirma", reg.getHashFirma()
                    ));
                }
            }
        } catch (Exception ignored) {}

        java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("valid", true);
        result.put("documentoId", matchedDoc.getId());
        result.put("nombreOriginal", matchedDoc.getNombreOriginal());
        result.put("version", matchedRev.getVersion());
        result.put("sha256Hash", matchedRev.getSha256Hash());
        result.put("timestamp", matchedRev.getTimestamp() != null ? matchedRev.getTimestamp().toString() : null);
        result.put("autor", matchedRev.getUsuarioNombre());
        result.put("tramiteId", matchedDoc.getTramiteId());
        result.put("codigoSeguimiento", codigoSeg);
        result.put("clienteNombre", clienteNombre);
        result.put("tenantId", matchedDoc.getTenantId());
        result.put("firmantes", firmantes);
        result.put("mensaje", "Documento auténtico verificado criptográficamente en BPM Inteligente.");
        return ResponseEntity.ok(result);
    }

    @lombok.Data
    @lombok.Builder
    @lombok.NoArgsConstructor
    @lombok.AllArgsConstructor
    public static class PrerequisitosResponse {
        private String tramiteId;
        private List<String> requisitosIniciales;
        private String pasoActivo;
        private List<String> documentosRequeridosPaso;
        private List<ArchivoDetalle> archivosSubidos;
    }

    @lombok.Data
    @lombok.Builder
    @lombok.NoArgsConstructor
    @lombok.AllArgsConstructor
    public static class ArchivoDetalle {
        private String nombre;
        private String id;
        private String url;
    }
}
