package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.*;
import com.bpm.inteligente.domain.enums.EstadoRegistro;
import com.bpm.inteligente.domain.enums.EstadoTramite;
import com.bpm.inteligente.domain.enums.TipoActividad;
import com.bpm.inteligente.domain.enums.TipoRuta;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.exception.ResourceNotFoundException;
import com.bpm.inteligente.repository.DocumentoBorradorRepository;
import com.bpm.inteligente.repository.RegistroActividadRepository;
import com.bpm.inteligente.repository.TramiteRepository;
import com.bpm.inteligente.repository.UsuarioRepository;
import com.bpm.inteligente.util.FileMediaUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import com.bpm.inteligente.config.TenantContext;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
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

    @Value("${ai.microservice.url:http://localhost:8000}")
    private String aiMicroserviceUrl;

    @Value("${ai.microservice.secret:dev_secret_local_only}")
    private String aiApiSecret;

    /**
     * El funcionario toma una tarea pendiente y pasa a EN_PROGRESO.
     */
    @Transactional
    public RegistroActividad tomarTarea(String registroId, String userId) {
        RegistroActividad registro = buscarPorId(registroId);

        if (registro.getEstado() != EstadoRegistro.PENDIENTE && 
            !(registro.getEstado() == EstadoRegistro.EN_PROGRESO && registro.getEjecutadoPor() == null)) {
            throw new BusinessRuleException(
                    "Solo se pueden tomar tareas en estado PENDIENTE o en progreso sin asignar. Estado actual: " + registro.getEstado());
        }

        Usuario user = usuarioRepo.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Usuario", "id", userId));

        registro.setEjecutadoPorId(userId);
        registro.setEjecutadoPor(user.getNombre() + " " + user.getApellido());
        registro.setEstado(EstadoRegistro.EN_PROGRESO);
        return registroRepo.save(registro);
    }

    /**
     * El funcionario completa su tarea enviando el formulario dinámico.
     * Al marcarse como HECHO, el motor lee la siguiente transición
     * y genera automáticamente el siguiente RegistroActividad.
     *
     * Si la actividad destino es FIN, se marca el trámite como COMPLETADO.
     */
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

        // 1. Validar estado
        if (registro.getEstado() != EstadoRegistro.EN_PROGRESO) {
            throw new BusinessRuleException(
                    "Solo se pueden completar tareas EN_PROGRESO. Estado actual: " + registro.getEstado());
        }

        if (registro.getEjecutadoPor() == null) {
            throw new BusinessRuleException(
                    "La tarea debe tener un funcionario asignado antes de completarla.");
        }

        Tramite tramite = tramiteRepo.findById(registro.getTramiteId())
                .orElseThrow(() -> new ResourceNotFoundException("Tramite", "id", registro.getTramiteId()));

        PoliticaNegocio politica = politicaService.buscarPorId(tramite.getPoliticaId());
        Actividad actActual = null;
        try {
            actActual = buscarActividadEnPolitica(politica, registro.getActividadId());
        } catch (Exception ignored) {}

        if (actActual != null && actActual.isRequiereFirmaElectronica()
                && (firmaElectronicaDataUrl == null || firmaElectronicaDataUrl.isBlank())) {
            throw new BusinessRuleException(
                    "La actividad '" + actActual.getNombre() + "' requiere Firma Electrónica obligatoria para completarse.");
        }

        // 2. Guardar formulario dinámico, firma electrónica (si aplica) y marcar como HECHO
        registro.setEsquemaFormulario(esquemaFormulario);
        registro.setDatosFormulario(datosFormulario);
        registro.setArchivos(archivos != null ? archivos : new java.util.ArrayList<>());
        registro.setNotas(notas != null ? notas : "");

        if (firmaElectronicaDataUrl != null && !firmaElectronicaDataUrl.isBlank()) {
            String firmante = (firmanteNombre != null && !firmanteNombre.isBlank())
                    ? firmanteNombre : registro.getEjecutadoPor();
            Instant ahora = Instant.now();
            String firmaPayload = registro.getId() + "|" + tramite.getId() + "|" + firmante + "|" + ahora.toEpochMilli() + "|" + firmaElectronicaDataUrl;
            String hashFirma = FileMediaUtils.sha256Hex(firmaPayload.getBytes(StandardCharsets.UTF_8));
            registro.setFirmaElectronicaDataUrl(firmaElectronicaDataUrl);
            registro.setFirmanteNombre(firmante);
            registro.setFirmadoEn(ahora);
            registro.setHashFirma(hashFirma);

            auditService.registrar(
                    tramite.getTenantId(),
                    registro.getEjecutadoPorId(),
                    firmante,
                    "FIRMA_ELECTRONICA",
                    "RegistroActividad",
                    registro.getId(),
                    "Firma electrónica estampada en '" + registro.getActividadNombre() + "' (SHA-256: " + hashFirma + ")");
        }

        registro.setEstado(EstadoRegistro.HECHO);
        registro.setCompletadoEn(Instant.now());
        registroRepo.save(registro);

        // Registrar documentos en el Repositorio Documental Versionado (MongoDB + S3 context)
        Usuario usuarioActual = null;
        try {
            String currentUserId = TenantContext.getCurrentUserId();
            if (currentUserId != null) {
                usuarioActual = usuarioRepo.findById(currentUserId).orElse(null);
            }
        } catch (Exception e) {
            log.warn("No se pudo obtener el usuario del contexto al registrar documentos: {}", e.getMessage());
        }

        // 1. Registrar archivos adjuntos generales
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

        // 2. Registrar archivos dinámicos del formulario
        if (datosFormulario != null) {
            for (Map.Entry<String, Object> entry : datosFormulario.entrySet()) {
                Object val = entry.getValue();
                if (val instanceof Map) {
                    Map<?, ?> fileMap = (Map<?, ?>) val;
                    if (fileMap.containsKey("id") && fileMap.containsKey("nombre") && fileMap.containsKey("tipo")) {
                        try {
                            String fId = (String) fileMap.get("id");
                            String fNombre = (String) fileMap.get("nombre");
                            String fTipo = (String) fileMap.get("tipo");
                            
                            if (fId != null && !fId.trim().isEmpty() && !fId.startsWith("offline://")) {
                                documentoService.registrarDocumentoPreexistente(
                                        registro.getTramiteId(),
                                        fNombre,
                                        fId,
                                        fTipo,
                                        usuarioActual
                                );
                            }
                        } catch (Exception e) {
                            log.error("Error al registrar archivo de formulario dinámico en repositorio: {}", e.getMessage());
                        }
                    }
                }
            }
        }

        // 3. Motor de derivación: leer la política y avanzar
        derivar(registro, tramite, politica);

        return registro;
    }

    public RegistroActividad buscarPorId(String id) {
        return registroRepo.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("RegistroActividad", "id", id));
    }

    public List<RegistroActividad> listarPorTramite(String tramiteId) {
        return registroRepo.findByTramiteId(tramiteId);
    }

    /**
     * Bandeja de tareas: obtener registros PENDIENTE + EN_PROGRESO asignados a un funcionario.
     */
    public List<RegistroActividad> bandejaPendientes(String userId) {
        // Buscamos tanto por ID como por nombre (para retrocompatibilidad si es necesario, 
        // pero principalmente por ID ahora)
        return registroRepo.findByEjecutadoPorIdAndEstadoIn(
                userId, List.of(EstadoRegistro.PENDIENTE, EstadoRegistro.EN_PROGRESO));
    }

    /**
     * Tareas sin asignar en estado PENDIENTE (disponibles para cualquier funcionario del tenant).
     */
    public List<RegistroActividad> tareasNoAsignadas() {
        return registroRepo.findByEjecutadoPorIsNullAndEstado(EstadoRegistro.PENDIENTE);
    }

    /**
     * Bandeja de tareas por departamento.
     */
    public List<RegistroActividad> bandejaPorDepartamento(String deptoId) {
        return registroRepo.findByDepartamentoIdAndEstadoIn(
                deptoId, List.of(EstadoRegistro.PENDIENTE, EstadoRegistro.EN_PROGRESO));
    }

    /**
     * Tareas sin asignar por departamento.
     */
    public List<RegistroActividad> tareasNoAsignadasPorDepartamento(String deptoId) {
        return registroRepo.findByDepartamentoIdAndEjecutadoPorIsNullAndEstado(deptoId, EstadoRegistro.PENDIENTE);
    }

    /**
     * Historial de tareas completadas por un usuario.
     */
    public List<RegistroActividad> historialPorUsuario(String userId) {
        return registroRepo.findByEjecutadoPorIdAndEstadoOrderByCompletadoEnDesc(userId, EstadoRegistro.HECHO);
    }

    // ══════════════════════════════════════════════════════════════
    // Motor de Derivación (State Machine)
    // ══════════════════════════════════════════════════════════════

    /**
     * Lee las transiciones salientes de la actividad recién completada.
     * Evalúa compuertas DECISION, paralelismo FORK y convergencia JOIN.
     * Si todas las ramas alcanzan FIN, marca el trámite como COMPLETADO.
     */
    private void derivar(RegistroActividad registroCompletado, Tramite tramite, PoliticaNegocio politica) {
        Map<String, Object> contextoDatos = recopilarDatosFormularioTramite(tramite.getId(), registroCompletado);
        Set<String> visitados = new HashSet<>();
        boolean algunDestinoEsFin = derivarDesdeActividad(
                registroCompletado.getActividadId(), tramite, politica, contextoDatos, visitados);

        if (algunDestinoEsFin) {
            verificarCompletitudTramite(tramite);
        }
    }

    private boolean derivarDesdeActividad(
            String actividadOrigenId,
            Tramite tramite,
            PoliticaNegocio politica,
            Map<String, Object> contextoDatos,
            Set<String> visitados) {

        if (!visitados.add(actividadOrigenId)) {
            log.warn("⚠️ Ciclo detectado en derivación sobre nodo {} para trámite {}", actividadOrigenId, tramite.getId());
            return false;
        }

        Actividad origen = buscarActividadEnPolitica(politica, actividadOrigenId);
        List<Transicion> salientes = politica.getTransiciones().stream()
                .filter(t -> Objects.equals(t.getOrigenId(), actividadOrigenId))
                .sorted(Comparator.comparingInt(Transicion::getPrioridad))
                .toList();

        if (salientes.isEmpty()) {
            return true;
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
        boolean algunDestinoEsFin = false;

        for (Transicion transicion : seleccionadas) {
            if (transicion.getDestinoId() == null) {
                log.warn("⚠️ Derivación: Transición con destino nulo detectada en política {}", politica.getId());
                continue;
            }
            Actividad destino = buscarActividadEnPolitica(politica, transicion.getDestinoId());
            if (procesarNodoDestino(destino, tramite, politica, contextoDatos, visitados)) {
                algunDestinoEsFin = true;
            }
        }
        return algunDestinoEsFin;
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

        // Fallback: primera transición sin condición o marcada como else/default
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

    private boolean procesarNodoDestino(
            Actividad destino,
            Tramite tramite,
            PoliticaNegocio politica,
            Map<String, Object> contextoDatos,
            Set<String> visitados) {

        if (destino.getTipo() == TipoActividad.FIN) {
            log.info("🏁 Derivación: Actividad destino es FIN para trámite {}", tramite.getId());
            return true;
        }

        String deptoId = resolverDepartamentoDeActividad(politica, destino.getId());

        if (destino.getTipo() == TipoActividad.JOIN) {
            List<RegistroActividad> registrosTramite = registroRepo.findByTramiteId(tramite.getId());
            boolean yaEjecutado = registrosTramite.stream()
                    .anyMatch(r -> Objects.equals(r.getActividadId(), destino.getId()) && r.getEstado() == EstadoRegistro.HECHO);
            if (yaEjecutado) {
                return false;
            }
            if (existenRamasPendientesHaciaJoin(destino.getId(), politica, registrosTramite)) {
                log.info("⏳ JOIN '{}' esperando convergencia de ramas paralelas en trámite {}", destino.getNombre(), tramite.getId());
                return false;
            }
            registrarNodoAutomaticoCompletado(destino, tramite, deptoId, "Motor BPM (JOIN)");
            return derivarDesdeActividad(destino.getId(), tramite, politica, contextoDatos, visitados);
        }

        if (destino.getTipo() == TipoActividad.DECISION
                || destino.getTipo() == TipoActividad.FORK
                || destino.getTipo() == TipoActividad.MERGE) {
            registrarNodoAutomaticoCompletado(destino, tramite, deptoId, "Motor BPM (" + destino.getTipo().name() + ")");
            return derivarDesdeActividad(destino.getId(), tramite, politica, contextoDatos, visitados);
        }

        if (destino.getTipo() == TipoActividad.WEBHOOK) {
            ejecutarNodoWebhook(destino, tramite, deptoId, contextoDatos);
            return derivarDesdeActividad(destino.getId(), tramite, politica, contextoDatos, visitados);
        }

        if (destino.getTipo() == TipoActividad.AGENTE_IA) {
            ejecutarNodoAgenteIa(destino, tramite, politica, deptoId, contextoDatos);
            return derivarDesdeActividad(destino.getId(), tramite, politica, contextoDatos, visitados);
        }

        // Actividad humana (TAREA / INICIO)
        RegistroActividad nuevoRegistro = RegistroActividad.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(tramite.getId())
                .tenantId(tramite.getTenantId())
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
            String docMsg = "Se requiere que subas los siguientes documentos para el paso '" + destino.getNombre() + "': " + String.join(", ", destino.getDocumentosRequeridos());
            notificationService.enviarNotificacionDocumentoRequerido(
                tramite,
                "DOCUMENTO_REQUERIDO_PASO",
                docMsg,
                destino.getDocumentosRequeridos(),
                destino.getNombre()
            );
        }
        return false;
    }

    private void registrarNodoAutomaticoCompletado(Actividad nodo, Tramite tramite, String deptoId, String ejecutor) {
        RegistroActividad autoReg = RegistroActividad.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(tramite.getId())
                .tenantId(tramite.getTenantId())
                .actividadId(nodo.getId())
                .actividadNombre(nodo.getNombre())
                .departamentoId(deptoId)
                .ejecutadoPor(ejecutor)
                .estado(EstadoRegistro.HECHO)
                .asignadoEn(Instant.now())
                .completadoEn(Instant.now())
                .esquemaFormulario(nodo.getEsquemaFormulario() != null ? nodo.getEsquemaFormulario() : new HashMap<>())
                .build();
        registroRepo.save(autoReg);
    }

    private void ejecutarNodoWebhook(Actividad nodo, Tramite tramite, String deptoId, Map<String, Object> contextoDatos) {
        String url = nodo.getWebhookUrl();
        String metodoStr = nodo.getWebhookMetodo() != null ? nodo.getWebhookMetodo().toUpperCase().trim() : "POST";
        String resultadoNota;

        if (url == null || url.isBlank()) {
            resultadoNota = "Webhook sin URL configurada; paso automático completado sin envío externo.";
        } else {
            try {
                SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
                rf.setConnectTimeout(4000);
                rf.setReadTimeout(6000);
                RestTemplate rt = new RestTemplate(rf);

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
                log.warn("⚠️ Error ejecutando Webhook '{}' en trámite {}: {}", url, tramite.getId(), ex.getMessage());
                resultadoNota = "Webhook falló (" + url + "): " + ex.getMessage();
            }
        }

        RegistroActividad webReg = RegistroActividad.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(tramite.getId())
                .tenantId(tramite.getTenantId())
                .actividadId(nodo.getId())
                .actividadNombre(nodo.getNombre())
                .departamentoId(deptoId)
                .ejecutadoPor("Motor BPM (WEBHOOK)")
                .estado(EstadoRegistro.HECHO)
                .notas(resultadoNota)
                .asignadoEn(Instant.now())
                .completadoEn(Instant.now())
                .build();
        registroRepo.save(webReg);

        auditService.registrar(tramite.getTenantId(), "sistema", "Motor BPM (WEBHOOK)",
                "EJECUTAR_WEBHOOK", "Tramite", tramite.getId(), resultadoNota);
    }

    @SuppressWarnings("unchecked")
    private void ejecutarNodoAgenteIa(
            Actividad nodo,
            Tramite tramite,
            PoliticaNegocio politica,
            String deptoId,
            Map<String, Object> contextoDatos) {

        String razonamiento = "Análisis automático completado por Agente IA.";
        Map<String, Object> camposNuevos = Map.of();

        try {
            SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
            rf.setConnectTimeout(5000);
            rf.setReadTimeout(20000);
            RestTemplate rt = new RestTemplate(rf);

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
            Map<String, Object> res = rt.postForObject(baseUrl + "/api/ai/agent/execute-node", new HttpEntity<>(reqBody, headers), Map.class);
            if (res != null) {
                if (res.get("razonamiento") != null) {
                    razonamiento = String.valueOf(res.get("razonamiento"));
                }
                if (res.get("camposActualizados") instanceof Map<?, ?> map) {
                    Map<String, Object> tmp = new LinkedHashMap<>();
                    map.forEach((k, v) -> tmp.put(String.valueOf(k), v));
                    camposNuevos = tmp;
                    contextoDatos.putAll(tmp);
                }
                Object borradorHtmlObj = res.get("borradorHtml");
                if (borradorHtmlObj != null && !String.valueOf(borradorHtmlObj).isBlank() && borradorRepo != null) {
                    String html = String.valueOf(borradorHtmlObj);
                    DocumentoBorrador borrador = borradorRepo.findByTramiteId(tramite.getId())
                            .orElseGet(() -> DocumentoBorrador.builder()
                                    .id(UUID.randomUUID().toString())
                                    .tramiteId(tramite.getId())
                                    .tenantId(tramite.getTenantId())
                                    .nombre("Borrador_IA_" + (tramite.getCodigoSeguimiento() != null ? tramite.getCodigoSeguimiento() : tramite.getId()))
                                    .build());
                    if (!borrador.isArchivado()) {
                        borrador.setContenidoHtml(html);
                        borrador.setModificadoPor("Agente IA (" + nodo.getNombre() + ")");
                        borrador.setActualizadoEn(Instant.now());
                        borradorRepo.save(borrador);
                    }
                }
            }
        } catch (Exception ex) {
            log.warn("⚠️ Agente IA en fallback local para nodo '{}': {}", nodo.getNombre(), ex.getMessage());
            razonamiento = "Agente IA ejecutado en modo offline de respaldo (datos evaluados: " + contextoDatos.size() + " campos).";
        }

        RegistroActividad iaReg = RegistroActividad.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(tramite.getId())
                .tenantId(tramite.getTenantId())
                .actividadId(nodo.getId())
                .actividadNombre(nodo.getNombre())
                .departamentoId(deptoId)
                .ejecutadoPor("Agente IA Autónomo")
                .estado(EstadoRegistro.HECHO)
                .datosFormulario(new HashMap<>(camposNuevos))
                .razonamientoAgenteIa(razonamiento)
                .notas("Chain-of-Thought IA: " + razonamiento)
                .asignadoEn(Instant.now())
                .completadoEn(Instant.now())
                .build();
        registroRepo.save(iaReg);

        auditService.registrar(tramite.getTenantId(), "agente-ia", "Agente IA Autónomo",
                "AGENTE_IA_EJECUTADO", "Tramite", tramite.getId(),
                "Nodo '" + nodo.getNombre() + "': " + razonamiento);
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
        if (registros != null) {
            for (RegistroActividad r : registros) {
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

    /**
     * Verifica si todos los registros del trámite están en HECHO.
     * Si es así, marca el trámite como COMPLETADO.
     */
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
                System.err.println("Error al enviar notificación de completitud de trámite: " + e.getMessage());
            }
        }
    }

    private void compilarBorradorSiExiste(String tramiteId) {
        try {
            String currentUserId = TenantContext.getCurrentUserId();
            Usuario supervisor = null;
            if (currentUserId != null) {
                supervisor = usuarioRepo.findById(currentUserId).orElse(null);
            }
            documentoService.compilarYArchivarDocumentoBorrador(tramiteId, supervisor);
            log.info("Borrador compilador/archivador invocado con éxito para tramite {}", tramiteId);
        } catch (ResourceNotFoundException rnfe) {
            log.debug("No se encontró borrador para el trámite {}, omitiendo compilación.", tramiteId);
        } catch (Exception e) {
            log.error("Error al compilar y archivar borrador al finalizar tramite {}: {}", tramiteId, e.getMessage());
        }
    }

    /**
     * Busca una actividad por ID dentro de todas las calles de la política.
     */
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
