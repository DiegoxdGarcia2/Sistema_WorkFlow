package com.bpm.inteligente.service;

import com.bpm.inteligente.config.TenantContext;
import com.bpm.inteligente.domain.*;
import com.bpm.inteligente.domain.enums.EstadoRegistro;
import com.bpm.inteligente.domain.enums.EstadoTramite;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.domain.enums.TipoActividad;
import com.bpm.inteligente.domain.enums.TipoRuta;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.exception.ConflictException;
import com.bpm.inteligente.exception.ResourceNotFoundException;
import com.bpm.inteligente.repository.*;
import com.bpm.inteligente.util.FileMediaUtils;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.CompoundIndexDefinition;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

@Slf4j
@Service
public class RegistroActividadService {

    private final RegistroActividadRepository registroRepo;
    private final TramiteRepository tramiteRepo;
    private final PoliticaNegocioService politicaService;
    private final UsuarioRepository usuarioRepo;
    private final DocumentoService documentoService;
    private final NotificationService notificationService;
    private final ConditionEvaluatorService conditionEvaluator;
    private final DocumentoBorradorRepository borradorRepo;
    private final AuditService auditService;

    @Autowired(required = false)
    private MongoTemplate mongoTemplate;

    @Autowired(required = false)
    private DocumentoVersionadoRepository documentoRepo;

    @Autowired(required = false)
    private CargoRepository cargoRepo;

    @Autowired(required = false)
    private OnlyOfficeService onlyOfficeService;

    @Autowired(required = false)
    private HtmlSanitizerService htmlSanitizer = new HtmlSanitizerService();

    @Autowired(required = false)
    private SsrfUrlValidator ssrfValidator = new SsrfUrlValidator();

    @Autowired(required = false)
    private ResilientHttpExecutor resilientHttpExecutor;

    @Autowired(required = false)
    @Qualifier("webhookRestTemplate")
    private RestTemplate webhookRestTemplate;

    @Autowired(required = false)
    @Qualifier("aiRestTemplate")
    private RestTemplate aiRestTemplate;

    @Value("${ai.microservice.url:http://localhost:8000}")
    private String aiMicroserviceUrl;

    @Value("${ai.microservice.secret:dev_secret_local_only}")
    private String aiApiSecret;

    /**
     * Constructor retrocompatible de 9 argumentos usado por Phase2EngineAndSubscriptionTest.
     */
    @Autowired
    public RegistroActividadService(
            RegistroActividadRepository registroRepo,
            TramiteRepository tramiteRepo,
            PoliticaNegocioService politicaService,
            UsuarioRepository usuarioRepo,
            DocumentoService documentoService,
            NotificationService notificationService,
            ConditionEvaluatorService conditionEvaluator,
            DocumentoBorradorRepository borradorRepo,
            AuditService auditService) {
        this.registroRepo = registroRepo;
        this.tramiteRepo = tramiteRepo;
        this.politicaService = politicaService;
        this.usuarioRepo = usuarioRepo;
        this.documentoService = documentoService;
        this.notificationService = notificationService;
        this.conditionEvaluator = conditionEvaluator;
        this.borradorRepo = borradorRepo;
        this.auditService = auditService;
    }

    @PostConstruct
    public void ensurePartialJoinIndex() {
        if (mongoTemplate == null) return;
        try {
            Document keys = new Document("tramiteId", 1)
                    .append("actividadId", 1)
                    .append("joinCycle", 1);
            CompoundIndexDefinition idx = new CompoundIndexDefinition(keys);
            idx.named("idx_unique_join_cycle")
                    .unique()
                    .partial(PartialIndexFilter.of(Criteria.where("joinCycle").exists(true)));
            mongoTemplate.indexOps(RegistroActividad.class).ensureIndex(idx);
        } catch (Exception e) {
            log.debug("No se pudo asegurar índice parcial joinCycle (puede estar mockeado): {}", e.getMessage());
        }
    }

    /**
     * El funcionario toma una tarea pendiente de forma atómica y pasa a EN_PROGRESO.
     */
    @Transactional
    public RegistroActividad tomarTarea(String registroId, String userId) {
        Usuario user = usuarioRepo.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Usuario", "id", userId));

        String currentTenant = TenantContext.getCurrentTenant();
        String currentUserId = TenantContext.getCurrentUserId();

        if (currentTenant != null && user.getTenantId() != null && !Objects.equals(currentTenant, user.getTenantId())) {
            throw new AccessDeniedException("El usuario pertenece a otro tenant.");
        }
        if (currentUserId != null && !Objects.equals(currentUserId, userId)) {
            Usuario caller = usuarioRepo.findById(currentUserId).orElse(null);
            if (caller == null || caller.getRol() != RolUsuario.ADMINISTRADOR) {
                throw new AccessDeniedException("No tiene permisos para tomar tareas en nombre de otro funcionario.");
            }
        }

        RegistroActividad snapshot = buscarPorId(registroId);
        if (currentTenant != null && snapshot.getTenantId() != null && !Objects.equals(currentTenant, snapshot.getTenantId())) {
            throw new AccessDeniedException("No tiene acceso a tareas de otro tenant.");
        }

        Tramite tramite = tramiteRepo.findById(snapshot.getTramiteId())
                .orElseThrow(() -> new ResourceNotFoundException("Tramite", "id", snapshot.getTramiteId()));
        if (tramite.getEstado() == EstadoTramite.CANCELADO || tramite.getEstado() == EstadoTramite.COMPLETADO) {
            throw new BusinessRuleException("No se pueden tomar tareas de un trámite en estado " + tramite.getEstado());
        }

        if (user.getRol() != RolUsuario.ADMINISTRADOR
                && snapshot.getDepartamentoId() != null && !snapshot.getDepartamentoId().isBlank()
                && !Objects.equals(snapshot.getDepartamentoId(), user.getDepartamentoId())) {
            throw new AccessDeniedException("Esta tarea pertenece a otro departamento.");
        }

        if (snapshot.getEstado() != EstadoRegistro.PENDIENTE
                && !(snapshot.getEstado() == EstadoRegistro.EN_PROGRESO && snapshot.getEjecutadoPor() == null)) {
            throw new ConflictException(
                    "La tarea ya fue tomada o cambió de estado. Estado actual: " + snapshot.getEstado());
        }

        Instant ahora = Instant.now();
        String fullName = (user.getNombre() + " " + (user.getApellido() != null ? user.getApellido() : "")).trim();
        long esperaSeg = snapshot.getAsignadoEn() != null
                ? Math.max(0L, Duration.between(snapshot.getAsignadoEn(), ahora).getSeconds())
                : 0L;
        Double costoHoraBs = resolverCostoHoraBs(user);

        if (mongoTemplate != null) {
            Query q = Query.query(new Criteria().andOperator(
                    Criteria.where("_id").is(registroId),
                    new Criteria().orOperator(
                            Criteria.where("estado").is(EstadoRegistro.PENDIENTE),
                            Criteria.where("estado").is(EstadoRegistro.EN_PROGRESO).and("ejecutadoPor").is(null)
                    )
            ));
            Update u = new Update()
                    .set("ejecutadoPorId", userId)
                    .set("ejecutadoPor", fullName)
                    .set("estado", EstadoRegistro.EN_PROGRESO)
                    .set("tomadoEn", ahora)
                    .set("tiempoEsperaSegundos", esperaSeg);
            if (costoHoraBs != null) {
                u.set("costoHoraSnapshotBs", costoHoraBs);
            }
            RegistroActividad claimed = mongoTemplate.findAndModify(
                    q, u, FindAndModifyOptions.options().returnNew(true), RegistroActividad.class);
            if (claimed == null) {
                throw new ConflictException("La tarea ya fue tomada por otro funcionario o cambió de estado.");
            }
            return claimed;
        }

        snapshot.setEjecutadoPorId(userId);
        snapshot.setEjecutadoPor(fullName);
        snapshot.setEstado(EstadoRegistro.EN_PROGRESO);
        snapshot.setTomadoEn(ahora);
        snapshot.setTiempoEsperaSegundos(esperaSeg);
        if (costoHoraBs != null) {
            snapshot.setCostoHoraSnapshotBs(costoHoraBs);
        }
        return registroRepo.save(snapshot);
    }

    @Transactional
    public RegistroActividad completarTarea(
            String registroId,
            Map<String, Object> esquemaFormulario,
            Map<String, Object> datosFormulario,
            List<RegistroActividad.ArchivoInfo> archivos,
            String notas) {
        return completarTarea(registroId, esquemaFormulario, datosFormulario, archivos, notas, null, null);
    }

    @Transactional
    public RegistroActividad completarTarea(
            String registroId,
            Map<String, Object> esquemaFormulario,
            Map<String, Object> datosFormulario,
            List<RegistroActividad.ArchivoInfo> archivos,
            String notas,
            String firmaElectronicaDataUrl,
            String firmanteNombre) {

        RegistroActividad registro = buscarPorId(registroId);

        // 1. Validar estado de la tarea
        if (registro.getEstado() != EstadoRegistro.EN_PROGRESO) {
            throw new BusinessRuleException(
                    "Solo se pueden completar tareas EN_PROGRESO. Estado actual: " + registro.getEstado());
        }

        if (registro.getEjecutadoPor() == null) {
            throw new BusinessRuleException(
                    "La tarea debe tener un funcionario asignado antes de completarla.");
        }

        final String tramiteId = registro.getTramiteId();
        Tramite tramite = tramiteRepo.findById(tramiteId)
                .orElseThrow(() -> new ResourceNotFoundException("Tramite", "id", tramiteId));

        if (tramite.getEstado() == EstadoTramite.CANCELADO || tramite.getEstado() == EstadoTramite.COMPLETADO) {
            throw new BusinessRuleException(
                    "No se pueden completar tareas de un trámite en estado " + tramite.getEstado());
        }

        // 2. Validar aislamiento Multi-Tenant, propiedad del ejecutor y departamento
        String currentTenant = TenantContext.getCurrentTenant();
        String currentUserId = TenantContext.getCurrentUserId();
        if (currentTenant != null && registro.getTenantId() != null && !Objects.equals(currentTenant, registro.getTenantId())) {
            throw new AccessDeniedException("No tiene permisos sobre tareas de otro tenant.");
        }

        Usuario usuarioActual = null;
        if (currentUserId != null) {
            usuarioActual = usuarioRepo.findById(currentUserId).orElse(null);
            if (usuarioActual != null && usuarioActual.getRol() != RolUsuario.ADMINISTRADOR) {
                if (registro.getEjecutadoPorId() != null && !Objects.equals(currentUserId, registro.getEjecutadoPorId())) {
                    throw new AccessDeniedException("Solo el funcionario asignado puede completar esta tarea.");
                }
                if (registro.getDepartamentoId() != null && !registro.getDepartamentoId().isBlank()
                        && !Objects.equals(registro.getDepartamentoId(), usuarioActual.getDepartamentoId())) {
                    throw new AccessDeniedException("Esta tarea pertenece a otro departamento.");
                }
            }
        }

        PoliticaNegocio politica = politicaService.buscarPorId(tramite.getPoliticaId());
        Actividad actActual = null;
        try {
            actActual = buscarActividadEnPolitica(politica, registro.getActividadId());
        } catch (Exception ignored) {}

        // 3. Validar firma electrónica obligatoria
        if (actActual != null && actActual.isRequiereFirmaElectronica()
                && (firmaElectronicaDataUrl == null || firmaElectronicaDataUrl.isBlank())) {
            throw new BusinessRuleException(
                    "La actividad '" + actActual.getNombre() + "' requiere Firma Electrónica obligatoria para completarse.");
        }

        // 4. Validar campos obligatorios y rangos del formulario dinámico
        Map<String, Object> esquemaAutoritativo = (actActual != null && actActual.getEsquemaFormulario() != null && !actActual.getEsquemaFormulario().isEmpty())
                ? actActual.getEsquemaFormulario()
                : esquemaFormulario;
        validarDatosFormularioDinamico(esquemaAutoritativo, datosFormulario);

        // 5. Validar documentos obligatorios requeridos
        if (actActual != null && actActual.getDocumentosRequeridos() != null && !actActual.getDocumentosRequeridos().isEmpty()) {
            validarDocumentosRequeridos(tramite.getId(), actActual.getDocumentosRequeridos(), archivos);
        }

        // 6. Calcular métricas BI de duración y SLA
        Instant ahora = Instant.now();
        Instant inicioTrabajo = registro.getTomadoEn() != null ? registro.getTomadoEn() : registro.getAsignadoEn();
        long duracionSeg = inicioTrabajo != null ? Math.max(0L, Duration.between(inicioTrabajo, ahora).getSeconds()) : 0L;
        long totalDesdeAsignacionSeg = registro.getAsignadoEn() != null
                ? Math.max(0L, Duration.between(registro.getAsignadoEn(), ahora).getSeconds())
                : duracionSeg;
        Integer slaSnap = registro.getSlaMinutosSnapshot() != null
                ? registro.getSlaMinutosSnapshot()
                : (actActual != null ? actActual.getSlaMinutos() : null);
        boolean cumpleSla = !registro.isSlaBreached() && (slaSnap == null || slaSnap <= 0 || totalDesdeAsignacionSeg <= slaSnap * 60L);

        if (registro.getCostoHoraSnapshotBs() == null && registro.getEjecutadoPorId() != null) {
            Usuario execUser = usuarioActual != null && Objects.equals(usuarioActual.getId(), registro.getEjecutadoPorId())
                    ? usuarioActual
                    : usuarioRepo.findById(registro.getEjecutadoPorId()).orElse(null);
            registro.setCostoHoraSnapshotBs(resolverCostoHoraBs(execUser));
        }

        // 7. Guardar estado, formulario, firma electrónica y transición atómica EN_PROGRESO -> HECHO
        Map<String, Object> safeEsquema = esquemaFormulario != null ? esquemaFormulario : new HashMap<>();
        Map<String, Object> safeDatos = datosFormulario != null ? datosFormulario : new HashMap<>();
        List<RegistroActividad.ArchivoInfo> safeArchivos = archivos != null ? archivos : new ArrayList<>();
        String safeNotas = notas != null ? notas : "";

        String hashFirma = null;
        String firmante = null;
        if (firmaElectronicaDataUrl != null && !firmaElectronicaDataUrl.isBlank()) {
            firmante = (firmanteNombre != null && !firmanteNombre.isBlank()) ? firmanteNombre : registro.getEjecutadoPor();
            String firmaPayload = registro.getId() + "|" + tramite.getId() + "|" + firmante + "|" + ahora.toEpochMilli() + "|" + firmaElectronicaDataUrl;
            hashFirma = FileMediaUtils.sha256Hex(firmaPayload.getBytes(StandardCharsets.UTF_8));
            registro.setFirmaElectronicaDataUrl(firmaElectronicaDataUrl);
            registro.setFirmanteNombre(firmante);
            registro.setFirmadoEn(ahora);
            registro.setHashFirma(hashFirma);
        }

        registro.setEsquemaFormulario(safeEsquema);
        registro.setDatosFormulario(safeDatos);
        registro.setArchivos(safeArchivos);
        registro.setNotas(safeNotas);
        registro.setPoliticaId(registro.getPoliticaId() != null ? registro.getPoliticaId() : tramite.getPoliticaId());
        registro.setSlaMinutosSnapshot(slaSnap);
        registro.setDuracionSegundos(duracionSeg);
        registro.setCumpleSla(cumpleSla);
        registro.setEstado(EstadoRegistro.HECHO);
        registro.setCompletadoEn(ahora);

        if (mongoTemplate != null) {
            Query q = Query.query(Criteria.where("_id").is(registroId).and("estado").is(EstadoRegistro.EN_PROGRESO));
            Update u = new Update()
                    .set("esquemaFormulario", safeEsquema)
                    .set("datosFormulario", safeDatos)
                    .set("archivos", safeArchivos)
                    .set("notas", safeNotas)
                    .set("politicaId", registro.getPoliticaId())
                    .set("slaMinutosSnapshot", slaSnap)
                    .set("duracionSegundos", duracionSeg)
                    .set("cumpleSla", cumpleSla)
                    .set("estado", EstadoRegistro.HECHO)
                    .set("completadoEn", ahora);
            if (registro.getCostoHoraSnapshotBs() != null) {
                u.set("costoHoraSnapshotBs", registro.getCostoHoraSnapshotBs());
            }
            if (hashFirma != null) {
                u.set("firmaElectronicaDataUrl", firmaElectronicaDataUrl)
                        .set("firmanteNombre", firmante)
                        .set("firmadoEn", ahora)
                        .set("hashFirma", hashFirma);
            }
            RegistroActividad updated = mongoTemplate.findAndModify(
                    q, u, FindAndModifyOptions.options().returnNew(true), RegistroActividad.class);
            if (updated == null) {
                throw new ConflictException("La tarea ya fue completada por otra solicitud concurrente.");
            }
            registro = updated;
        } else {
            registro = registroRepo.save(registro);
        }

        if (hashFirma != null) {
            auditService.registrar(
                    tramite.getTenantId(),
                    registro.getEjecutadoPorId(),
                    firmante,
                    "FIRMA_ELECTRONICA",
                    "RegistroActividad",
                    registro.getId(),
                    "Firma electrónica estampada en '" + registro.getActividadNombre() + "' (SHA-256: " + hashFirma + ")");
        }

        // Registrar documentos en el Repositorio Documental Versionado
        if (archivos != null) {
            for (RegistroActividad.ArchivoInfo arch : archivos) {
                try {
                    documentoService.registrarDocumentoPreexistente(
                            registro.getTramiteId(),
                            arch.getNombre(),
                            arch.getId(),
                            arch.getTipo(),
                            usuarioActual
                    );
                } catch (Exception e) {
                    log.error("Error al registrar archivo adjunto en repositorio: {}", e.getMessage());
                }
            }
        }

        if (datosFormulario != null) {
            for (Map.Entry<String, Object> entry : datosFormulario.entrySet()) {
                Object val = entry.getValue();
                if (val instanceof Map<?, ?> fileMap) {
                    if (fileMap.containsKey("id") && fileMap.containsKey("nombre") && fileMap.containsKey("tipo")) {
                        try {
                            String fId = String.valueOf(fileMap.get("id"));
                            String fNombre = String.valueOf(fileMap.get("nombre"));
                            String fTipo = String.valueOf(fileMap.get("tipo"));
                            if (!fId.isBlank() && !"null".equals(fId) && !fId.startsWith("offline://")) {
                                documentoService.registrarDocumentoPreexistente(
                                        registro.getTramiteId(), fNombre, fId, fTipo, usuarioActual);
                            }
                        } catch (Exception e) {
                            log.error("Error al registrar archivo de formulario dinámico: {}", e.getMessage());
                        }
                    }
                }
            }
        }

        // 8. Motor de derivación BFS en dos fases
        derivar(registro, tramite, politica);

        return registro;
    }

    private void validarDatosFormularioDinamico(Map<String, Object> esquema, Map<String, Object> datos) {
        if (esquema == null || esquema.isEmpty()) return;
        Object rawFields = esquema.get("fields");
        if (!(rawFields instanceof List<?> fields) || fields.isEmpty()) return;

        for (Object fObj : fields) {
            if (!(fObj instanceof Map<?, ?> f)) continue;
            String key = f.get("key") != null ? String.valueOf(f.get("key")) : null;
            if (key == null || key.isBlank()) continue;
            String label = f.get("label") != null ? String.valueOf(f.get("label")) : key;
            boolean required = Boolean.TRUE.equals(f.get("required"));
            Object val = datos != null ? datos.get(key) : null;

            if (required && isMissingFieldValue(val)) {
                throw new BusinessRuleException("El campo obligatorio '" + label + "' es requerido.");
            }
            if (isMissingFieldValue(val)) continue;

            String type = f.get("type") != null ? String.valueOf(f.get("type")).toLowerCase() : "text";
            Object rawValids = f.get("validations");
            Map<?, ?> valids = rawValids instanceof Map<?, ?> m ? m : Map.of();

            if ("number".equals(type)) {
                double num;
                try {
                    num = val instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(val).trim());
                } catch (NumberFormatException nfe) {
                    throw new BusinessRuleException("El campo '" + label + "' debe ser numérico válido.");
                }
                if (valids.get("min") instanceof Number minN && num < minN.doubleValue()) {
                    throw new BusinessRuleException("El campo '" + label + "' no puede ser menor a " + minN);
                }
                if (valids.get("max") instanceof Number maxN && num > maxN.doubleValue()) {
                    throw new BusinessRuleException("El campo '" + label + "' no puede ser mayor a " + maxN);
                }
            } else if (valids.get("pattern") instanceof String pat && !pat.isBlank() && pat.length() <= 120) {
                String strVal = String.valueOf(val);
                if (strVal.length() <= 2000 && !Pattern.matches(pat, strVal)) {
                    String customMsg = valids.get("customMsg") != null ? String.valueOf(valids.get("customMsg"))
                            : "El campo '" + label + "' no cumple el formato esperado.";
                    throw new BusinessRuleException(customMsg);
                }
            }
        }
    }

    private boolean isMissingFieldValue(Object val) {
        if (val == null) return true;
        if (val instanceof String s) return s.trim().isEmpty();
        if (val instanceof Collection<?> c) return c.isEmpty();
        if (val instanceof Map<?, ?> m) return m.isEmpty();
        return false;
    }

    private void validarDocumentosRequeridos(
            String tramiteId,
            List<String> requeridos,
            List<RegistroActividad.ArchivoInfo> archivos) {
        List<DocumentoVersionado> docsExistentes = documentoRepo != null
                ? documentoRepo.findByTramiteIdAndEstado(tramiteId, "ACTIVO")
                : List.of();

        for (String req : requeridos) {
            if (req == null || req.isBlank()) continue;
            String reqNorm = req.trim().toLowerCase();

            boolean enArchivos = archivos != null && archivos.stream().anyMatch(a -> {
                if (a == null) return false;
                if (a.getNombreRequisito() != null && a.getNombreRequisito().trim().equalsIgnoreCase(req.trim())) {
                    return true;
                }
                return a.getNombre() != null && a.getNombre().toLowerCase().contains(reqNorm);
            });

            boolean enRepo = docsExistentes != null && docsExistentes.stream().anyMatch(d ->
                    d.getNombreOriginal() != null && d.getNombreOriginal().toLowerCase().contains(reqNorm));

            if (!enArchivos && !enRepo) {
                throw new BusinessRuleException("Falta adjuntar el documento obligatorio: '" + req + "'.");
            }
        }
    }

    private Double resolverCostoHoraBs(Usuario user) {
        if (user == null || cargoRepo == null) return null;
        try {
            List<Cargo> cargos = cargoRepo.findByTenantId(user.getTenantId());
            if (cargos == null || cargos.isEmpty()) return null;
            if (user.getCargoId() != null && !user.getCargoId().isBlank()) {
                for (Cargo c : cargos) {
                    if (Objects.equals(c.getId(), user.getCargoId()) && c.getSalarioBase() != null && c.getSalarioBase() > 0) {
                        return Math.round((c.getSalarioBase() / 160.0) * 100.0) / 100.0;
                    }
                }
            }
            if (user.getCargo() != null && !user.getCargo().isBlank()) {
                for (Cargo c : cargos) {
                    if (c.getNombre() != null && c.getNombre().equalsIgnoreCase(user.getCargo().trim())
                            && c.getSalarioBase() != null && c.getSalarioBase() > 0) {
                        return Math.round((c.getSalarioBase() / 160.0) * 100.0) / 100.0;
                    }
                }
            }
            double avg = cargos.stream()
                    .filter(c -> c.getSalarioBase() != null && c.getSalarioBase() > 0)
                    .mapToDouble(Cargo::getSalarioBase)
                    .average()
                    .orElse(0.0);
            return avg > 0 ? Math.round((avg / 160.0) * 100.0) / 100.0 : null;
        } catch (Exception e) {
            return null;
        }
    }

    public RegistroActividad buscarPorId(String id) {
        return registroRepo.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("RegistroActividad", "id", id));
    }

    public List<RegistroActividad> listarPorTramite(String tramiteId) {
        return registroRepo.findByTramiteId(tramiteId);
    }

    public List<RegistroActividad> bandejaPendientes(String userId) {
        return registroRepo.findByEjecutadoPorIdAndEstadoIn(
                userId, List.of(EstadoRegistro.PENDIENTE, EstadoRegistro.EN_PROGRESO));
    }

    public List<RegistroActividad> tareasNoAsignadas() {
        String tenantId = TenantContext.getCurrentTenant();
        if (tenantId != null && !tenantId.isBlank()) {
            return registroRepo.findByTenantIdAndEjecutadoPorIsNullAndEstado(tenantId, EstadoRegistro.PENDIENTE);
        }
        return registroRepo.findByEjecutadoPorIsNullAndEstado(EstadoRegistro.PENDIENTE);
    }

    public List<RegistroActividad> bandejaPorDepartamento(String deptoId) {
        return registroRepo.findByDepartamentoIdAndEstadoIn(
                deptoId, List.of(EstadoRegistro.PENDIENTE, EstadoRegistro.EN_PROGRESO));
    }

    public List<RegistroActividad> tareasNoAsignadasPorDepartamento(String deptoId) {
        return registroRepo.findByDepartamentoIdAndEjecutadoPorIsNullAndEstado(deptoId, EstadoRegistro.PENDIENTE);
    }

    public List<RegistroActividad> historialPorUsuario(String userId) {
        return registroRepo.findByEjecutadoPorIdAndEstadoOrderByCompletadoEnDesc(userId, EstadoRegistro.HECHO);
    }

    // ══════════════════════════════════════════════════════════════
    // Motor de Derivación (Wavefront BFS en Dos Fases)
    // ══════════════════════════════════════════════════════════════

    private void derivar(RegistroActividad registroCompletado, Tramite tramite, PoliticaNegocio politica) {
        Map<String, Object> contextoDatos = recopilarDatosFormularioTramite(tramite.getId(), registroCompletado);
        Deque<String> frontier = new ArrayDeque<>();
        Set<String> visitedInWave = new HashSet<>();
        LinkedHashSet<String> deferredJoins = new LinkedHashSet<>();

        frontier.add(registroCompletado.getActividadId());
        boolean algunDestinoEsFin = false;

        while (!frontier.isEmpty() || !deferredJoins.isEmpty()) {
            while (!frontier.isEmpty()) {
                String origenId = frontier.poll();
                if (!visitedInWave.add(origenId)) {
                    log.warn("⚠️ Ciclo detectado en derivación sobre nodo {} para trámite {}", origenId, tramite.getId());
                    continue;
                }

                Actividad origen = buscarActividadEnPolitica(politica, origenId);
                List<Transicion> salientes = politica.getTransiciones().stream()
                        .filter(t -> Objects.equals(t.getOrigenId(), origenId))
                        .sorted(Comparator.comparingInt(Transicion::getPrioridad))
                        .toList();

                if (salientes.isEmpty()) {
                    // Dead-end nunca autocompleta el trámite; solo los nodos FIN completan.
                    log.warn("⚠️ Nodo '{}' sin transiciones salientes en política {}; trámite {} permanece en progreso.",
                            origen.getNombre(), politica.getId(), tramite.getId());
                    continue;
                }

                if (tramite.getEstado() == EstadoTramite.INICIADO) {
                    tramite.setEstado(EstadoTramite.EN_PROGRESO);
                    tramiteRepo.save(tramite);
                    notificationService.enviarNotificacionTramite(
                            tramite,
                            "TRAMITE_EN_PROGRESO",
                            "Tu trámite '" + (politica != null ? politica.getNombre() : "Desconocido") + "' ahora está EN PROGRESO."
                    );
                }

                List<Transicion> seleccionadas = seleccionarTransiciones(origen, salientes, contextoDatos);
                List<Actividad> destinos = new ArrayList<>();
                for (Transicion transicion : seleccionadas) {
                    if (transicion.getDestinoId() == null) {
                        log.warn("⚠️ Derivación: Transición con destino nulo detectada en política {}", politica.getId());
                        continue;
                    }
                    destinos.add(buscarActividadEnPolitica(politica, transicion.getDestinoId()));
                }

                // Fase 1: Materializar todas las tareas humanas hermanas primero antes de expandir automáticos/JOIN
                List<Actividad> automaticos = new ArrayList<>();
                for (Actividad destino : destinos) {
                    if (destino.getTipo() == TipoActividad.FIN) {
                        log.info("🏁 Derivación: Actividad destino es FIN para trámite {}", tramite.getId());
                        algunDestinoEsFin = true;
                    } else if (destino.getTipo() == TipoActividad.JOIN) {
                        deferredJoins.add(destino.getId());
                    } else if (esNodoAutomatico(destino.getTipo())) {
                        automaticos.add(destino);
                    } else {
                        crearTareaHumanaPendiente(destino, tramite, politica);
                    }
                }

                // Fase 1b: Ejecutar nodos automáticos y empujarlos a la frontera
                for (Actividad auto : automaticos) {
                    if (ejecutarYEncolarAutomatico(auto, tramite, politica, contextoDatos)) {
                        frontier.add(auto.getId());
                    }
                }
            }

            // Fase 2: Evaluar compuertas JOIN diferidas cuando TODAS las ramas paralelas ya fueron materializadas
            if (!deferredJoins.isEmpty()) {
                List<String> joinsToCheck = new ArrayList<>(deferredJoins);
                deferredJoins.clear();
                List<RegistroActividad> registrosTramite = registroRepo.findByTramiteId(tramite.getId());

                for (String joinId : joinsToCheck) {
                    Actividad joinAct = buscarActividadEnPolitica(politica, joinId);
                    if (puedeDispararJoin(joinId, politica, registrosTramite)) {
                        int existingJoins = (int) registrosTramite.stream()
                                .filter(r -> Objects.equals(r.getActividadId(), joinId) && r.getEstado() == EstadoRegistro.HECHO)
                                .count();
                        String deptoId = resolverDepartamentoDeActividad(politica, joinId);
                        String calleId = resolverCalleIdDeActividad(politica, joinId);
                        try {
                            RegistroActividad joinReg = RegistroActividad.builder()
                                    .id(UUID.randomUUID().toString())
                                    .tramiteId(tramite.getId())
                                    .tenantId(tramite.getTenantId())
                                    .politicaId(tramite.getPoliticaId())
                                    .calleId(calleId)
                                    .actividadId(joinAct.getId())
                                    .actividadNombre(joinAct.getNombre())
                                    .departamentoId(deptoId)
                                    .ejecutadoPor("Motor BPM (JOIN)")
                                    .estado(EstadoRegistro.HECHO)
                                    .joinCycle(existingJoins + 1)
                                    .asignadoEn(Instant.now())
                                    .completadoEn(Instant.now())
                                    .esquemaFormulario(joinAct.getEsquemaFormulario() != null ? joinAct.getEsquemaFormulario() : new HashMap<>())
                                    .build();
                            registroRepo.save(joinReg);
                            registrosTramite.add(joinReg);
                            frontier.add(joinId);
                        } catch (DuplicateKeyException dke) {
                            log.info("JOIN '{}' ciclo {} ya disparado por hilo concurrente en trámite {}.",
                                    joinAct.getNombre(), existingJoins + 1, tramite.getId());
                        }
                    } else {
                        log.info("⏳ JOIN '{}' esperando convergencia de ramas paralelas en trámite {}",
                                joinAct.getNombre(), tramite.getId());
                    }
                }
            }
        }

        if (algunDestinoEsFin) {
            verificarCompletitudTramite(tramite);
        }
    }

    private boolean esNodoAutomatico(TipoActividad tipo) {
        return tipo == TipoActividad.DECISION
                || tipo == TipoActividad.FORK
                || tipo == TipoActividad.MERGE
                || tipo == TipoActividad.WEBHOOK
                || tipo == TipoActividad.AGENTE_IA;
    }

    private boolean ejecutarYEncolarAutomatico(
            Actividad destino, Tramite tramite, PoliticaNegocio politica, Map<String, Object> contextoDatos) {
        String deptoId = resolverDepartamentoDeActividad(politica, destino.getId());
        String calleId = resolverCalleIdDeActividad(politica, destino.getId());
        if (destino.getTipo() == TipoActividad.DECISION
                || destino.getTipo() == TipoActividad.FORK
                || destino.getTipo() == TipoActividad.MERGE) {
            registrarNodoAutomaticoCompletado(destino, tramite, deptoId, calleId, "Motor BPM (" + destino.getTipo().name() + ")");
            return true;
        }
        if (destino.getTipo() == TipoActividad.WEBHOOK) {
            ejecutarNodoWebhook(destino, tramite, deptoId, calleId, contextoDatos);
            return true;
        }
        if (destino.getTipo() == TipoActividad.AGENTE_IA) {
            return ejecutarNodoAgenteIa(destino, tramite, politica, deptoId, calleId, contextoDatos);
        }
        return false;
    }

    private void crearTareaHumanaPendiente(Actividad destino, Tramite tramite, PoliticaNegocio politica) {
        String deptoId = resolverDepartamentoDeActividad(politica, destino.getId());
        String calleId = resolverCalleIdDeActividad(politica, destino.getId());
        RegistroActividad nuevoRegistro = RegistroActividad.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(tramite.getId())
                .tenantId(tramite.getTenantId())
                .politicaId(tramite.getPoliticaId())
                .calleId(calleId)
                .prioridad("NORMAL")
                .slaMinutosSnapshot(destino.getSlaMinutos())
                .actividadId(destino.getId())
                .actividadNombre(destino.getNombre())
                .departamentoId(deptoId)
                .estado(EstadoRegistro.PENDIENTE)
                .asignadoEn(Instant.now())
                .esquemaFormulario(destino.getEsquemaFormulario() != null ? destino.getEsquemaFormulario() : new HashMap<>())
                .build();
        registroRepo.save(nuevoRegistro);

        notificationService.enviarNotificacionTramite(
                tramite,
                "TRAMITE_PASO_ACTUALIZADO",
                "Tu trámite '" + (politica != null ? politica.getNombre() : "Desconocido") + "' avanzó a la fase: " + destino.getNombre()
        );

        if (destino.getDocumentosRequeridos() != null && !destino.getDocumentosRequeridos().isEmpty()) {
            String docMsg = "Se requiere que subas los siguientes documentos para el paso '" + destino.getNombre() + "': "
                    + String.join(", ", destino.getDocumentosRequeridos());
            notificationService.enviarNotificacionDocumentoRequerido(
                    tramite,
                    "DOCUMENTO_REQUERIDO_PASO",
                    docMsg,
                    destino.getDocumentosRequeridos(),
                    destino.getNombre()
            );
        }
    }

    private boolean puedeDispararJoin(String joinId, PoliticaNegocio politica, List<RegistroActividad> registrosTramite) {
        if (existenRamasPendientesHaciaJoin(joinId, politica, registrosTramite)) {
            return false;
        }
        Instant lastJoinAt = registrosTramite.stream()
                .filter(r -> Objects.equals(r.getActividadId(), joinId) && r.getEstado() == EstadoRegistro.HECHO)
                .map(r -> r.getCompletadoEn() != null ? r.getCompletadoEn() : r.getAsignadoEn())
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(Instant.EPOCH);

        if (Instant.EPOCH.equals(lastJoinAt)) {
            return true;
        }
        // En ciclos repetitivos, exigir al menos un upstream completado posterior al último JOIN
        return registrosTramite.stream()
                .filter(r -> r.getEstado() == EstadoRegistro.HECHO && !Objects.equals(r.getActividadId(), joinId))
                .filter(r -> puedeAlcanzar(r.getActividadId(), joinId, politica.getTransiciones()))
                .anyMatch(r -> {
                    Instant ts = r.getCompletadoEn() != null ? r.getCompletadoEn() : r.getAsignadoEn();
                    return ts != null && ts.isAfter(lastJoinAt);
                });
    }

    private List<Transicion> seleccionarTransiciones(
            Actividad origen,
            List<Transicion> salientes,
            Map<String, Object> contextoDatos) {

        boolean esCondicional = origen.getTipo() == TipoActividad.DECISION
                || salientes.stream().anyMatch(t -> t.getTipoRuta() == TipoRuta.CONDICIONAL);

        if (!esCondicional) {
            return salientes;
        }

        for (Transicion t : salientes) {
            String cond = t.getCondicion();
            if (cond != null && !cond.isBlank()
                    && !"else".equalsIgnoreCase(cond.trim())
                    && !"default".equalsIgnoreCase(cond.trim())) {
                if (conditionEvaluator.evaluar(cond, contextoDatos)) {
                    log.info("🔀 Condición '{}' evaluada TRUE -> ruta {}", cond, t.getDestinoId());
                    return List.of(t);
                }
            }
        }

        for (Transicion t : salientes) {
            String cond = t.getCondicion();
            if (cond == null || cond.isBlank()
                    || "else".equalsIgnoreCase(cond.trim())
                    || "default".equalsIgnoreCase(cond.trim())) {
                log.info("🔀 Ninguna condición específica coincidió, usando ruta por defecto -> {}", t.getDestinoId());
                return List.of(t);
            }
        }

        log.warn("⚠️ Ninguna transición condicional coincidió en '{}'; tomando primera por prioridad.", origen.getNombre());
        return List.of(salientes.get(0));
    }

    private void registrarNodoAutomaticoCompletado(
            Actividad nodo, Tramite tramite, String deptoId, String calleId, String ejecutor) {
        Instant now = Instant.now();
        RegistroActividad autoReg = RegistroActividad.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(tramite.getId())
                .tenantId(tramite.getTenantId())
                .politicaId(tramite.getPoliticaId())
                .calleId(calleId)
                .actividadId(nodo.getId())
                .actividadNombre(nodo.getNombre())
                .departamentoId(deptoId)
                .ejecutadoPor(ejecutor)
                .estado(EstadoRegistro.HECHO)
                .asignadoEn(now)
                .tomadoEn(now)
                .completadoEn(now)
                .duracionSegundos(0L)
                .tiempoEsperaSegundos(0L)
                .cumpleSla(true)
                .esquemaFormulario(nodo.getEsquemaFormulario() != null ? nodo.getEsquemaFormulario() : new HashMap<>())
                .build();
        registroRepo.save(autoReg);
    }

    private void ejecutarNodoWebhook(
            Actividad nodo, Tramite tramite, String deptoId, String calleId, Map<String, Object> contextoDatos) {
        String url = nodo.getWebhookUrl();
        String metodoStr = nodo.getWebhookMetodo() != null ? nodo.getWebhookMetodo().toUpperCase().trim() : "POST";
        String resultadoNota;
        boolean fallback = false;
        String errorDetalle = null;

        if (url == null || url.isBlank()) {
            resultadoNota = "Webhook sin URL configurada; paso automático completado sin envío externo.";
        } else {
            try {
                SsrfUrlValidator validator = ssrfValidator != null ? ssrfValidator : new SsrfUrlValidator();
                validator.validateExternalWebhookUrl(url);

                RestTemplate rt = webhookRestTemplate != null ? webhookRestTemplate : createDefaultWebhookRestTemplate();

                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.APPLICATION_JSON);
                if (nodo.getWebhookHeaders() != null) {
                    nodo.getWebhookHeaders().forEach(headers::set);
                }

                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("tramiteId", tramite.getId());
                payload.put("codigoSeguimiento", tramite.getCodigoSeguimiento());
                payload.put("tenantId", tramite.getTenantId());
                payload.put("actividadNombre", nodo.getNombre());
                payload.put("datosFormulario", contextoDatos);

                HttpMethod method = "PUT".equals(metodoStr) ? HttpMethod.PUT : HttpMethod.POST;
                ResponseEntity<String> resp = rt.exchange(url, method, new HttpEntity<>(payload, headers), String.class);
                resultadoNota = "Webhook " + method.name() + " a " + url + " -> HTTP " + resp.getStatusCode().value();
            } catch (Exception ex) {
                fallback = true;
                errorDetalle = ex.getMessage();
                log.warn("⚠️ Error ejecutando Webhook '{}' en trámite {}: {}", url, tramite.getId(), ex.getMessage());
                resultadoNota = "Webhook falló (" + url + "): " + ex.getMessage();
            }
        }

        Instant now = Instant.now();
        RegistroActividad webReg = RegistroActividad.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(tramite.getId())
                .tenantId(tramite.getTenantId())
                .politicaId(tramite.getPoliticaId())
                .calleId(calleId)
                .actividadId(nodo.getId())
                .actividadNombre(nodo.getNombre())
                .departamentoId(deptoId)
                .ejecutadoPor("Motor BPM (WEBHOOK)")
                .estado(EstadoRegistro.HECHO)
                .notas(resultadoNota)
                .fallbackEjecutado(fallback)
                .errorDetalle(errorDetalle)
                .asignadoEn(now)
                .tomadoEn(now)
                .completadoEn(now)
                .duracionSegundos(0L)
                .tiempoEsperaSegundos(0L)
                .cumpleSla(true)
                .build();
        registroRepo.save(webReg);

        auditService.registrar(tramite.getTenantId(), "sistema", "Motor BPM (WEBHOOK)",
                fallback ? "WEBHOOK_FALLBACK" : "EJECUTAR_WEBHOOK", "Tramite", tramite.getId(), resultadoNota);
    }

    @SuppressWarnings("unchecked")
    private boolean ejecutarNodoAgenteIa(
            Actividad nodo,
            Tramite tramite,
            PoliticaNegocio politica,
            String deptoId,
            String calleId,
            Map<String, Object> contextoDatos) {

        String razonamiento = "Análisis automático completado por Agente IA.";
        Map<String, Object> camposNuevos = new HashMap<>();
        boolean fallback = false;
        String errorDetalle = null;

        try {
            RestTemplate rt = aiRestTemplate != null ? aiRestTemplate : createDefaultAiRestTemplate();

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-API-Secret", aiApiSecret != null ? aiApiSecret : "dev_secret_local_only");

            Map<String, Object> reqBody = new LinkedHashMap<>();
            reqBody.put("tramite_id", tramite.getId());
            reqBody.put("politica_nombre", politica != null ? politica.getNombre() : "Proceso");
            reqBody.put("actividad_nombre", nodo.getNombre());
            reqBody.put("instruccion", nodo.getAgenteIaInstruccion() != null
                    ? nodo.getAgenteIaInstruccion()
                    : "Evalúa los datos del trámite, valida consistencia y redacta un borrador preliminar de resolución.");
            reqBody.put("datos_formulario", contextoDatos);

            String baseUrl = aiMicroserviceUrl != null ? aiMicroserviceUrl : "http://localhost:8000";
            Map<String, Object> res = resilientHttpExecutor != null
                    ? resilientHttpExecutor.execute("ai-microservice",
                    () -> rt.postForObject(baseUrl + "/api/ai/agent/execute-node", new HttpEntity<>(reqBody, headers), Map.class))
                    : rt.postForObject(baseUrl + "/api/ai/agent/execute-node", new HttpEntity<>(reqBody, headers), Map.class);

            if (res != null) {
                if (res.get("razonamiento") != null) {
                    razonamiento = String.valueOf(res.get("razonamiento"));
                }
                if (res.get("camposActualizados") instanceof Map<?, ?> map) {
                    map.forEach((k, v) -> camposNuevos.put(String.valueOf(k), v));
                    contextoDatos.putAll(camposNuevos);
                }
                Object borradorHtmlObj = res.get("borradorHtml");
                if (borradorHtmlObj != null && !String.valueOf(borradorHtmlObj).isBlank() && borradorRepo != null) {
                    HtmlSanitizerService sanitizer = htmlSanitizer != null ? htmlSanitizer : new HtmlSanitizerService();
                    String safeHtml = sanitizer.sanitizeRichHtml(String.valueOf(borradorHtmlObj));

                    DocumentoBorrador borrador = borradorRepo.findByTramiteId(tramite.getId())
                            .orElseGet(() -> DocumentoBorrador.builder()
                                    .id(UUID.randomUUID().toString())
                                    .tramiteId(tramite.getId())
                                    .tenantId(tramite.getTenantId())
                                    .nombre("Borrador_IA_" + (tramite.getCodigoSeguimiento() != null ? tramite.getCodigoSeguimiento() : tramite.getId()))
                                    .build());
                    if (!borrador.isArchivado()) {
                        borrador.setContenidoHtml(safeHtml);
                        borrador.setModificadoPor("Agente IA (" + nodo.getNombre() + ")");
                        borrador.setActualizadoEn(Instant.now());
                        borrador = borradorRepo.save(borrador);

                        if (onlyOfficeService != null && onlyOfficeService.isEnabled()) {
                            try {
                                onlyOfficeService.syncHtmlToTramiteOfficeDraft(
                                        tramite, borrador, safeHtml, "Agente IA (" + nodo.getNombre() + ")");
                            } catch (Exception ooEx) {
                                log.debug("Sincronización ONLYOFFICE post-AgenteIA omitida: {}", ooEx.getMessage());
                            }
                        }
                    }
                }
            }
        } catch (Exception ex) {
            fallback = true;
            errorDetalle = ex.getMessage();
            log.warn("⚠️ Agente IA en fallback local para nodo '{}': {}", nodo.getNombre(), ex.getMessage());
            razonamiento = "Agente IA ejecutado en modo offline de respaldo (datos evaluados: " + contextoDatos.size() + " campos).";
            camposNuevos.put("_agenteIaFallback", true);
            camposNuevos.put("_agenteIaError", ex.getMessage());
        }

        boolean bloquearEnFallo = fallback && nodo.isAgenteIaFalloBloquea();
        Instant now = Instant.now();
        RegistroActividad iaReg = RegistroActividad.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(tramite.getId())
                .tenantId(tramite.getTenantId())
                .politicaId(tramite.getPoliticaId())
                .calleId(calleId)
                .actividadId(nodo.getId())
                .actividadNombre(nodo.getNombre())
                .departamentoId(deptoId)
                .ejecutadoPor(bloquearEnFallo ? null : "Agente IA Autónomo")
                .estado(bloquearEnFallo ? EstadoRegistro.PENDIENTE : EstadoRegistro.HECHO)
                .datosFormulario(camposNuevos)
                .razonamientoAgenteIa(razonamiento)
                .fallbackEjecutado(fallback)
                .errorDetalle(errorDetalle)
                .notas((bloquearEnFallo ? "[Requiere revisión manual] " : "Chain-of-Thought IA: ") + razonamiento)
                .asignadoEn(now)
                .tomadoEn(bloquearEnFallo ? null : now)
                .completadoEn(bloquearEnFallo ? null : now)
                .duracionSegundos(bloquearEnFallo ? null : 0L)
                .tiempoEsperaSegundos(bloquearEnFallo ? null : 0L)
                .cumpleSla(bloquearEnFallo ? null : true)
                .build();
        registroRepo.save(iaReg);

        auditService.registrar(tramite.getTenantId(), "agente-ia", "Agente IA Autónomo",
                fallback ? "AGENTE_IA_FALLBACK" : "AGENTE_IA_EJECUTADO",
                "Tramite", tramite.getId(),
                "Nodo '" + nodo.getNombre() + "': " + razonamiento);

        return !bloquearEnFallo;
    }

    private RestTemplate createDefaultWebhookRestTemplate() {
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory() {
            @Override
            protected void prepareConnection(java.net.HttpURLConnection connection, String httpMethod) throws java.io.IOException {
                super.prepareConnection(connection, httpMethod);
                connection.setInstanceFollowRedirects(false);
            }
        };
        rf.setConnectTimeout(4000);
        rf.setReadTimeout(6000);
        return new RestTemplate(rf);
    }

    private RestTemplate createDefaultAiRestTemplate() {
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(5000);
        rf.setReadTimeout(20000);
        return new RestTemplate(rf);
    }

    private boolean existenRamasPendientesHaciaJoin(
            String joinId,
            PoliticaNegocio politica,
            List<RegistroActividad> registrosTramite) {
        for (RegistroActividad reg : registrosTramite) {
            if (reg.getEstado() != EstadoRegistro.HECHO && !Objects.equals(reg.getActividadId(), joinId)) {
                if (puedeAlcanzar(reg.getActividadId(), joinId, politica.getTransiciones())) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean puedeAlcanzar(String origenId, String destinoObjetivoId, List<Transicion> transiciones) {
        if (origenId == null || transiciones == null) return false;
        Set<String> seen = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(origenId);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            if (!seen.add(current)) continue;
            for (Transicion t : transiciones) {
                if (Objects.equals(t.getOrigenId(), current) && t.getDestinoId() != null) {
                    if (Objects.equals(t.getDestinoId(), destinoObjetivoId)) {
                        return true;
                    }
                    queue.add(t.getDestinoId());
                }
            }
        }
        return false;
    }

    private Map<String, Object> recopilarDatosFormularioTramite(String tramiteId, RegistroActividad actual) {
        Map<String, Object> combinado = new HashMap<>();
        List<RegistroActividad> registros = registroRepo.findByTramiteId(tramiteId);
        if (registros != null && !registros.isEmpty()) {
            List<RegistroActividad> ordenados = new ArrayList<>(registros);
            ordenados.sort(Comparator.comparing(r -> {
                if (r.getCompletadoEn() != null) return r.getCompletadoEn();
                if (r.getAsignadoEn() != null) return r.getAsignadoEn();
                return Instant.MIN;
            }));
            for (RegistroActividad r : ordenados) {
                if (r.getDatosFormulario() != null) {
                    combinado.putAll(r.getDatosFormulario());
                }
            }
        }
        if (actual != null && actual.getDatosFormulario() != null) {
            combinado.putAll(actual.getDatosFormulario());
        }
        return combinado;
    }

    private String resolverDepartamentoDeActividad(PoliticaNegocio politica, String actividadId) {
        if (politica.getCalles() == null) return null;
        return politica.getCalles().stream()
                .filter(Objects::nonNull)
                .filter(c -> c.getActividades() != null && c.getActividades().stream()
                        .anyMatch(a -> a != null && Objects.equals(a.getId(), actividadId)))
                .findFirst()
                .map(Calle::getDepartamentoId)
                .orElse(null);
    }

    private String resolverCalleIdDeActividad(PoliticaNegocio politica, String actividadId) {
        if (politica.getCalles() == null) return null;
        return politica.getCalles().stream()
                .filter(Objects::nonNull)
                .filter(c -> c.getActividades() != null && c.getActividades().stream()
                        .anyMatch(a -> a != null && Objects.equals(a.getId(), actividadId)))
                .findFirst()
                .map(Calle::getId)
                .orElse(null);
    }

    private void verificarCompletitudTramite(Tramite tramite) {
        List<RegistroActividad> registros = registroRepo.findByTramiteId(tramite.getId());
        boolean todosHechos = registros.stream()
                .allMatch(r -> r.getEstado() == EstadoRegistro.HECHO);

        if (todosHechos) {
            compilarBorradorSiExiste(tramite.getId());

            tramite.setEstado(EstadoTramite.COMPLETADO);
            tramite.setFinalizadoEn(Instant.now());
            Tramite saved = tramiteRepo.save(tramite);

            try {
                PoliticaNegocio politica = politicaService.buscarPorId(saved.getPoliticaId());
                notificationService.enviarNotificacionTramite(
                        saved,
                        "TRAMITE_COMPLETADO",
                        "¡Tu trámite '" + (politica != null ? politica.getNombre() : "Desconocido") + "' ha sido COMPLETADO con éxito!"
                );
            } catch (Exception e) {
                log.warn("Error al enviar notificación de completitud de trámite: {}", e.getMessage());
            }
        }
    }

    private void compilarBorradorSiExiste(String tramiteId) {
        try {
            String currentUserId = TenantContext.getCurrentUserId();
            Usuario usuarioActual = null;
            if (currentUserId != null) {
                usuarioActual = usuarioRepo.findById(currentUserId).orElse(null);
            }
            documentoService.compilarYArchivarDocumentoBorrador(tramiteId, usuarioActual);
            log.info("Borrador compilador/archivador invocado con éxito para tramite {}", tramiteId);
        } catch (ResourceNotFoundException rnfe) {
            log.debug("No se encontró borrador para el trámite {}, omitiendo compilación.", tramiteId);
        } catch (Exception e) {
            log.error("Error al compilar y archivar borrador al finalizar tramite {}: {}", tramiteId, e.getMessage());
        }
    }

    private Actividad buscarActividadEnPolitica(PoliticaNegocio politica, String actividadId) {
        if (actividadId == null) {
            throw new BusinessRuleException("Se intentó buscar una actividad con ID nulo");
        }
        return politica.getCalles().stream()
                .filter(Objects::nonNull)
                .flatMap(c -> c.getActividades() != null ? c.getActividades().stream() : java.util.stream.Stream.empty())
                .filter(Objects::nonNull)
                .filter(a -> Objects.equals(a.getId(), actividadId))
                .findFirst()
                .orElseThrow(() -> new BusinessRuleException(
                        "Actividad '" + actividadId + "' no encontrada en la política '" + (politica != null ? politica.getNombre() : "null") + "'"));
    }
}
