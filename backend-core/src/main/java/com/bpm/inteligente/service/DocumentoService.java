package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.*;
import com.bpm.inteligente.domain.enums.AccionDocumento;
import com.bpm.inteligente.domain.enums.EstadoRegistro;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.exception.ResourceNotFoundException;
import com.bpm.inteligente.repository.DocumentoVersionadoRepository;
import com.bpm.inteligente.repository.RegistroActividadRepository;
import com.bpm.inteligente.repository.TramiteRepository;
import com.bpm.inteligente.repository.DocumentoBorradorRepository;
import com.bpm.inteligente.dto.SocketMessageDTO;
import com.bpm.inteligente.repository.AuditLogRepository;
import com.bpm.inteligente.util.FileMediaUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentoService {

    private final DocumentoVersionadoRepository documentoRepo;
    private final TramiteRepository tramiteRepo;
    private final RegistroActividadRepository registroRepo;
    private final PoliticaNegocioService politicaService;
    private final S3StorageService s3StorageService;
    private final S3KeyBuilderService s3KeyBuilder;
    private final DocumentoBorradorRepository borradorRepo;
    private final ColaboracionService colaboracionService;
    private final DocumentoPermissionService permissionService;
    private final AuditService auditService;
    private final AuditLogRepository auditLogRepo;
    private final RestTemplate restTemplate = new RestTemplate();

    @Autowired(required = false)
    private SubscriptionQuotaService quotaService;

    @Autowired(required = false)
    private OnlyOfficeService onlyOfficeService;

    @Autowired(required = false)
    @Qualifier("aiRestTemplate")
    private RestTemplate aiRestTemplate;

    @Value("${ai.microservice.url:http://localhost:8000}")
    private String aiMicroserviceUrl;

    /** Secreto para autenticación inter-servicios */
    @Value("${ai.microservice.secret:dev_secret_local_only}")
    private String aiApiSecret;

    @Value("${stripe.frontend-url:http://localhost:4200}")
    private String frontendUrl;

    /**
     * Sube un nuevo documento a S3 y lo registra en MongoDB.
     */
    @Transactional
    public DocumentoVersionado subirDocumento(String tramiteId, String nombreOriginal, byte[] contenido, String contentType, Usuario usuario) {
        log.info("Subiendo documento: {} para el tramite: {}", nombreOriginal, tramiteId);
        
        Tramite tramite = tramiteRepo.findById(tramiteId)
                .orElseThrow(() -> new ResourceNotFoundException("Tramite", "id", tramiteId));

        // 1. Validar el aislamiento multi-tenant
        validarMultiTenant(tramite, usuario);

        if (quotaService != null && contenido != null) {
            quotaService.validarSubidaStorage(tramite.getTenantId(), contenido.length);
        }

        // 2. Validar acceso dinámico por "Calles"
        validarAccesoCalleActiva(tramite, usuario);

        // 3. Crear key de almacenamiento S3 con nombres legibles
        // s3://bucket-bpm/tenants/CRE/clientes/Diego_Garcia/politicas/Instalacion_Medidor/tramites/CRE-MED-001/v1_{nombreOriginal}
        String s3Key = s3KeyBuilder.buildKey(tramite, "v1_" + nombreOriginal);

        // 4. Subir a S3
        String resolvedMime = FileMediaUtils.resolveContentType(nombreOriginal, contentType);
        s3StorageService.uploadFile(s3Key, contenido, resolvedMime);
        String sha256 = FileMediaUtils.sha256Hex(contenido);

        // 5. Registrar en MongoDB
        DocumentoVersionado.Revision revision = DocumentoVersionado.Revision.builder()
                .version(1)
                .s3Key(s3Key)
                .s3Url(s3StorageService.generatePresignedUrl(s3Key))
                .accion(AccionDocumento.CREACION)
                .usuarioId(usuario.getId())
                .usuarioNombre(usuario.getNombre() + " " + usuario.getApellido())
                .rolUsuario(usuario.getRol())
                .timestamp(Instant.now())
                .sha256Hash(sha256)
                .build();

        DocumentoVersionado documento = DocumentoVersionado.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(tramiteId)
                .tenantId(tramite.getTenantId())
                .nombreOriginal(nombreOriginal)
                .tipoMime(resolvedMime)
                .tamanoBytes((long) contenido.length)
                .clasificacion("GENERAL")
                .origen("SUBIDA_TRAMITE")
                .creadoPorUsuarioId(usuario.getId())
                .departamentoOrigenId(usuario.getDepartamentoId())
                .permisos(permissionService.buildDefaultPermissions(usuario, "GENERAL"))
                .versionActual(1)
                .historial(new ArrayList<>(List.of(revision)))
                .creadoEn(Instant.now())
                .actualizadoEn(Instant.now())
                .build();

        DocumentoVersionado saved = documentoRepo.save(documento);
        auditService.registrar(tramite.getTenantId(), usuario.getId(),
                usuario.getNombre() + " " + usuario.getApellido(),
                "DOCUMENTO_SUBIDO", "DocumentoVersionado", saved.getId(),
                "Subido archivo " + nombreOriginal + " (v1)");
        return saved;
    }

    /**
     * Sube una nueva versión de un documento ya existente.
     */
    @Transactional
    public DocumentoVersionado subirNuevaVersion(String documentoId, byte[] contenido, String contentType, Usuario usuario) {
        log.info("Subiendo nueva versión del documento ID: {}", documentoId);

        DocumentoVersionado documento = documentoRepo.findById(documentoId)
                .orElseThrow(() -> new ResourceNotFoundException("DocumentoVersionado", "id", documentoId));

        Tramite tramite = documento.getTramiteId() != null
                ? tramiteRepo.findById(documento.getTramiteId()).orElse(null)
                : null;

        if (!permissionService.hasPermission(documento, usuario, "WRITE")) {
            throw new BusinessRuleException("No autorizado: No tienes permisos de escritura sobre este documento.");
        }
        if (quotaService != null && contenido != null) {
            quotaService.validarSubidaStorage(documento.getTenantId(), contenido.length);
        }
        if (tramite != null) {
            validarAccesoCalleActiva(tramite, usuario);
        }

        int nuevaVersion = documento.getVersionActual() + 1;
        String fileVersionName = "v" + nuevaVersion + "_" + documento.getNombreOriginal();
        String s3Key = tramite != null
                ? s3KeyBuilder.buildKey(tramite, fileVersionName)
                : s3KeyBuilder.buildGeneralKey(documento.getTenantId(), "general", fileVersionName);

        String resolvedMime = FileMediaUtils.resolveContentType(documento.getNombreOriginal(), contentType);
        s3StorageService.uploadFile(s3Key, contenido, resolvedMime);
        String sha256 = FileMediaUtils.sha256Hex(contenido);

        // 4. Actualizar MongoDB
        DocumentoVersionado.Revision revision = DocumentoVersionado.Revision.builder()
                .version(nuevaVersion)
                .s3Key(s3Key)
                .s3Url(s3StorageService.generatePresignedUrl(s3Key))
                .accion(AccionDocumento.MODIFICACION)
                .usuarioId(usuario.getId())
                .usuarioNombre(usuario.getNombre() + " " + usuario.getApellido())
                .rolUsuario(usuario.getRol())
                .timestamp(Instant.now())
                .sha256Hash(sha256)
                .build();

        documento.setVersionActual(nuevaVersion);
        documento.setTipoMime(resolvedMime);
        documento.setTamanoBytes((long) contenido.length);
        documento.getHistorial().add(revision);
        documento.setActualizadoEn(Instant.now());

        DocumentoVersionado saved = documentoRepo.save(documento);
        auditService.registrar(documento.getTenantId(), usuario.getId(),
                usuario.getNombre() + " " + usuario.getApellido(),
                "DOCUMENTO_NUEVA_VERSION", "DocumentoVersionado", saved.getId(),
                "Nueva versión v" + nuevaVersion + " de " + documento.getNombreOriginal());
        return saved;
    }

    /**
     * Lista todos los documentos activos de un trámite específico.
     */
    public List<DocumentoVersionado> listarDocumentos(String tramiteId, Usuario usuario) {
        Tramite tramite = tramiteRepo.findById(tramiteId)
                .orElseThrow(() -> new ResourceNotFoundException("Tramite", "id", tramiteId));

        validarAccesoConsulta(tramite, usuario);

        // Retorna todos los documentos con estado "ACTIVO"
        return documentoRepo.findByTramiteIdAndEstado(tramiteId, "ACTIVO");
    }

    /**
     * Obtiene el historial completo de revisiones de un documento.
     */
    public List<DocumentoVersionado.Revision> obtenerHistorial(String documentoId, Usuario usuario) {
        DocumentoVersionado documento = obtenerDocumento(documentoId, usuario);
        return documento.getHistorial();
    }

    /**
     * Genera una URL prefirmada temporal para descargar/visualizar la versión de un documento.
     */
    public String obtenerUrlVistaPrevia(String documentoId, int version, Usuario usuario) {
        DocumentoVersionado documento = obtenerDocumento(documentoId, usuario);

        DocumentoVersionado.Revision revision = documento.getHistorial().stream()
                .filter(r -> r.getVersion() == version)
                .findFirst()
                .orElseThrow(() -> new BusinessRuleException(String.format("La versión %d no existe para este documento", version)));

        // Registrar auditoría de lectura
        auditService.registrar(documento.getTenantId(), usuario.getId(),
                usuario.getNombre() + " " + usuario.getApellido(),
                "DOCUMENTO_LECTURA", "DocumentoVersionado", documento.getId(),
                "Consulta vista previa versión v" + version + " de " + documento.getNombreOriginal());

        return s3StorageService.generatePresignedUrl(revision.getS3Key());
    }

    /**
     * Elimina lógicamente un documento del trámite o repositorio.
     */
    @Transactional
    public DocumentoVersionado eliminarDocumento(String documentoId, Usuario usuario) {
        DocumentoVersionado documento = documentoRepo.findById(documentoId)
                .orElseThrow(() -> new ResourceNotFoundException("DocumentoVersionado", "id", documentoId));

        if (!permissionService.hasPermission(documento, usuario, "ADMIN")) {
            throw new BusinessRuleException("No autorizado: Se requiere permiso ADMIN para eliminar este documento.");
        }
        if (documento.getTramiteId() != null) {
            tramiteRepo.findById(documento.getTramiteId())
                    .ifPresent(tramite -> validarAccesoCalleActiva(tramite, usuario));
        }

        documento.setEstado("ELIMINADO");
        documento.setActualizadoEn(Instant.now());

        DocumentoVersionado.Revision revision = DocumentoVersionado.Revision.builder()
                .version(documento.getVersionActual())
                .s3Key("")
                .s3Url("")
                .accion(AccionDocumento.ELIMINACION_LOGICA)
                .usuarioId(usuario.getId())
                .usuarioNombre(usuario.getNombre() + " " + usuario.getApellido())
                .rolUsuario(usuario.getRol())
                .timestamp(Instant.now())
                .build();
        documento.getHistorial().add(revision);

        return documentoRepo.save(documento);
    }

    /**
     * Registra un documento pre-existente en AWS S3 en MongoDB, evitando duplicados
     * cuando el archivo ya fue registrado durante /api/archivos/upload y moviendo
     * archivos huérfanos en raíz S3 hacia la carpeta organizada del trámite.
     */
    @Transactional
    public DocumentoVersionado registrarDocumentoPreexistente(
            String tramiteId,
            String nombreOriginal,
            String s3Key,
            String contentType,
            Usuario usuario) {
        log.info("Registrando documento S3 preexistente: {} (ref: {}) para el tramite: {}", nombreOriginal, s3Key, tramiteId);

        if (s3Key == null || s3Key.isBlank()) {
            throw new BusinessRuleException("La referencia/s3Key del documento no puede ser vacía.");
        }

        Tramite tramite = tramiteRepo.findById(tramiteId)
                .orElseThrow(() -> new ResourceNotFoundException("Tramite", "id", tramiteId));

        if (usuario != null) {
            validarMultiTenant(tramite, usuario);
        }

        // 1. Si s3Key en realidad es el ID de un DocumentoVersionado ya existente (p.ej. al completar tarea), evitar duplicar
        Optional<DocumentoVersionado> existingById = documentoRepo.findById(s3Key);
        if (existingById.isPresent()) {
            DocumentoVersionado existing = existingById.get();
            if (existing.getTramiteId() == null || existing.getTramiteId().isBlank() || "GENERAL".equals(existing.getTramiteId())) {
                existing.setTramiteId(tramiteId);
                existing.setActualizadoEn(Instant.now());
                existing = documentoRepo.save(existing);
            }
            log.info("Documento {} ya estaba registrado con ID {}, omitiendo creación duplicada.", nombreOriginal, existing.getId());
            return existing;
        }

        // 2. Evitar duplicado si ya existe un documento activo para el trámite apuntando a la misma s3Key
        List<DocumentoVersionado> docsTramite = documentoRepo.findByTramiteIdAndEstado(tramiteId, "ACTIVO");
        for (DocumentoVersionado existing : docsTramite) {
            boolean matchesKey = existing.getHistorial() != null && existing.getHistorial().stream()
                    .anyMatch(r -> Objects.equals(s3Key, r.getS3Key()));
            if (matchesKey) {
                log.info("Documento con s3Key {} ya existe para el trámite {}, reutilizando ID {}.", s3Key, tramiteId, existing.getId());
                return existing;
            }
        }

        String safeName = (nombreOriginal != null && !nombreOriginal.isBlank()) ? nombreOriginal : s3Key;
        String resolvedMime = FileMediaUtils.resolveContentType(safeName, contentType);
        String finalS3Key = s3Key;
        byte[] downloadedBytes = null;

        // 3. Si el archivo fue subido antes del trámite (prerrequisitos_temporales o ruta sin estructura legible), organizarlo bajo tenants/... en S3
        if (s3StorageService.objectExists(s3Key)) {
            downloadedBytes = s3StorageService.downloadFile(s3Key);
            if (!s3KeyBuilder.isCanonicalHumanKey(s3Key)) {
                String organizedKey = s3KeyBuilder.buildKey(tramite, "v1_" + safeName);
                s3StorageService.uploadFile(organizedKey, downloadedBytes, resolvedMime);
                if (!organizedKey.equals(s3Key)) {
                    try {
                        s3StorageService.deleteFile(s3Key);
                    } catch (Exception ex) {
                        log.warn("No se pudo eliminar key temporal {} tras mover a {}: {}", s3Key, organizedKey, ex.getMessage());
                    }
                }
                finalS3Key = organizedKey;
                log.info("Archivo movido en S3 de key temporal {} -> {}", s3Key, finalS3Key);
            }
        } else {
            log.warn("El objeto S3 {} no fue encontrado en el bucket {} al registrar en MongoDB.", s3Key, s3StorageService.getBucketName());
        }

        String sha256 = (downloadedBytes != null && downloadedBytes.length > 0)
                ? FileMediaUtils.sha256Hex(downloadedBytes)
                : null;
        long tamanoBytes = downloadedBytes != null ? downloadedBytes.length : 0L;

        DocumentoVersionado.Revision revision = DocumentoVersionado.Revision.builder()
                .version(1)
                .s3Key(finalS3Key)
                .s3Url(s3StorageService.generatePresignedUrl(finalS3Key))
                .accion(AccionDocumento.CREACION)
                .usuarioId(usuario != null ? usuario.getId() : "sistema")
                .usuarioNombre(usuario != null ? (usuario.getNombre() + " " + usuario.getApellido()).trim() : "Sistema / Portal")
                .rolUsuario(usuario != null ? usuario.getRol() : null)
                .timestamp(Instant.now())
                .sha256Hash(sha256)
                .build();

        DocumentoVersionado documento = DocumentoVersionado.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(tramiteId)
                .tenantId(tramite.getTenantId())
                .nombreOriginal(safeName)
                .tipoMime(resolvedMime)
                .tamanoBytes(tamanoBytes)
                .clasificacion("GENERAL")
                .origen("SUBIDA_TRAMITE")
                .creadoPorUsuarioId(usuario != null ? usuario.getId() : null)
                .departamentoOrigenId(usuario != null ? usuario.getDepartamentoId() : null)
                .permisos(usuario != null ? permissionService.buildDefaultPermissions(usuario, "GENERAL") : new ArrayList<>())
                .versionActual(1)
                .historial(new ArrayList<>(List.of(revision)))
                .creadoEn(Instant.now())
                .actualizadoEn(Instant.now())
                .estado("ACTIVO")
                .build();

        return documentoRepo.save(documento);
    }

    // ── Validaciones de Acceso y Aislamiento ──────────────────────────────────────────

    private void validarMultiTenant(Tramite tramite, Usuario usuario) {
        if (!Objects.equals(tramite.getTenantId(), usuario.getTenantId())) {
            throw new BusinessRuleException("Acceso denegado: El trámite no pertenece al tenant del usuario actual.");
        }
    }

    private void validarAccesoConsulta(Tramite tramite, Usuario usuario) {
        validarMultiTenant(tramite, usuario);

        // Si el usuario es CLIENTE, solo puede consultar si es el dueño del trámite
        if (usuario.getRol() == RolUsuario.CLIENTE) {
            if (!Objects.equals(tramite.getClienteId(), usuario.getClienteId())) {
                throw new BusinessRuleException("Acceso denegado: El cliente no es propietario de este trámite.");
            }
        }
    }

    /**
     * Valida dinámicamente si el usuario pertenece al departamento/rol de la "Calle"
     * activa del flujo en este momento.
     */
    private void validarAccesoCalleActiva(Tramite tramite, Usuario usuario) {
        // El administrador está exceptuado del bloqueo
        if (usuario.getRol() == RolUsuario.ADMINISTRADOR) {
            return;
        }

        // 1. Obtener los registros de actividad actualmente activos en el trámite (PENDIENTE o EN_PROGRESO)
        List<RegistroActividad> registrosActivos = registroRepo.findByTramiteId(tramite.getId()).stream()
                .filter(r -> r.getEstado() == EstadoRegistro.PENDIENTE || r.getEstado() == EstadoRegistro.EN_PROGRESO)
                .toList();

        if (registrosActivos.isEmpty()) {
            throw new BusinessRuleException("No hay actividades activas actualmente en este trámite.");
        }

        // 2. Cargar la política de negocio para inspeccionar las calles
        PoliticaNegocio politica = politicaService.buscarPorId(tramite.getPoliticaId());

        // 3. Validar si el usuario pertenece al departamento asociado a la calle activa de al menos una actividad
        boolean tienePermiso = false;
        for (RegistroActividad registro : registrosActivos) {
            String actId = registro.getActividadId();

            Calle calleActiva = politica.getCalles().stream()
                    .filter(c -> c.getActividades() != null && c.getActividades().stream().anyMatch(a -> Objects.equals(a.getId(), actId)))
                    .findFirst()
                    .orElse(null);

            if (calleActiva != null) {
                // Si la calle no requiere departamento específico, cualquiera con permisos de funcionario puede subir
                if (calleActiva.getDepartamentoId() == null || calleActiva.getDepartamentoId().trim().isEmpty()) {
                    tienePermiso = true;
                    break;
                }
                
                // Si coincide el departamentoId del usuario con el de la calle, se permite
                if (Objects.equals(calleActiva.getDepartamentoId(), usuario.getDepartamentoId())) {
                    tienePermiso = true;
                    break;
                }
            }
        }

        if (!tienePermiso) {
            throw new BusinessRuleException("No autorizado: Tu departamento no pertenece a la calle activa de este trámite.");
        }
    }

    /**
     * Compila de forma síncrona el documento borrador, lo sube a S3 y lo registra en MongoDB con hash SHA-256.
     */
    @Transactional
    public DocumentoVersionado compilarYArchivarDocumentoBorrador(String tramiteId, Usuario usuario) {
        log.info("Iniciando compilación y archivado del borrador para tramite ID: {}", tramiteId);
        
        Tramite tramite = tramiteRepo.findById(tramiteId)
                .orElseThrow(() -> new ResourceNotFoundException("Tramite", "id", tramiteId));

        if (usuario != null) {
            validarMultiTenant(tramite, usuario);
        }

        java.util.Optional<DocumentoBorrador> borradorOpt = borradorRepo.findByTramiteId(tramiteId);
        if (borradorOpt.isEmpty()) {
            log.info("No se encontró borrador para el trámite {}, omitiendo compilación.", tramiteId);
            return null;
        }
        DocumentoBorrador borrador = borradorOpt.get();

        if (borrador.isArchivado()) {
            log.info("El borrador para tramite ID: {} ya estaba archivado. Retornando documento existente.", tramiteId);
            return documentoRepo.findByTramiteIdAndEstado(tramiteId, "ACTIVO").stream()
                    .filter(d -> d.getNombreOriginal().endsWith(".pdf"))
                    .findFirst()
                    .orElse(null);
        }

        // 0. Si el borrador fue editado en ONLYOFFICE más recientemente, sincronizar .docx -> HTML antes de compilar PDF
        if (onlyOfficeService != null) {
            try {
                onlyOfficeService.syncOfficeDraftToBorradorHtml(tramiteId);
                borrador = borradorRepo.findByTramiteId(tramiteId).orElse(borrador);
            } catch (Exception syncEx) {
                log.debug("Sincronización ONLYOFFICE previa a PDF omitida: {}", syncEx.getMessage());
            }
        }

        // 1. Bloquear borrador de forma persistente
        borrador.setArchivado(true);
        borrador.setActualizadoEn(Instant.now());
        if (usuario != null) {
            borrador.setModificadoPor(usuario.getNombre() + " " + usuario.getApellido());
        }
        borradorRepo.save(borrador);

        // 2. Notificar vía WebSocket bloqueo inmediato del editor colaborativo
        try {
            SocketMessageDTO lockMessage = SocketMessageDTO.builder()
                    .type("DOCUMENTO_ARCHIVADO")
                    .payload(Map.of(
                            "tramiteId", tramiteId,
                            "archivado", true,
                            "mensaje", "El borrador ha sido aprobado y congelado permanentemente."
                    ))
                    .build();
            colaboracionService.publishToDocRoom(tramiteId, lockMessage);
            log.info("Enviada señal WebSocket de bloqueo para trámite ID: {}", tramiteId);
        } catch (Exception e) {
            log.error("Error al enviar notificación WebSocket de bloqueo: {}", e.getMessage());
        }

        String finalDocId = UUID.randomUUID().toString();

        // 3. Invocar al microservicio WeasyPrint de FastAPI para compilar el HTML a PDF con Sello QR
        byte[] pdfBytes;
        try {
            String url = aiMicroserviceUrl + "/api/ai/documentos/compilar-pdf";
            List<RegistroActividad> registrosTramite = registroRepo.findByTramiteId(tramiteId);
            List<Map<String, Object>> firmantes = new ArrayList<>();
            if (registrosTramite != null) {
                for (RegistroActividad reg : registrosTramite) {
                    if (reg.getHashFirma() != null && !reg.getHashFirma().isBlank()) {
                        firmantes.add(Map.of(
                                "nombre", reg.getFirmanteNombre() != null ? reg.getFirmanteNombre() : (reg.getEjecutadoPor() != null ? reg.getEjecutadoPor() : "Funcionario"),
                                "actividad", reg.getActividadNombre() != null ? reg.getActividadNombre() : "Aprobación",
                                "fecha", reg.getFirmadoEn() != null ? reg.getFirmadoEn().toString() : "",
                                "hashFirma", reg.getHashFirma()
                        ));
                    }
                }
            }

            Map<String, Object> requestBody = new java.util.HashMap<>();
            requestBody.put("contenido_html", borrador.getContenidoHtml());
            requestBody.put("tramite_id", tramiteId);
            requestBody.put("codigo_seguimiento", tramite.getCodigoSeguimiento() != null ? tramite.getCodigoSeguimiento() : tramiteId);
            requestBody.put("documento_id", finalDocId);
            requestBody.put("verify_url", (frontendUrl != null ? frontendUrl : "http://localhost:4200") + "/tracking/verify/" + finalDocId);
            requestBody.put("firmantes", firmantes);
            log.info("Llamando a microservicio WeasyPrint en: {}", url);

            org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
            headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
            headers.set("X-API-Secret", aiApiSecret);
            org.springframework.http.HttpEntity<Map<String, Object>> entity = new org.springframework.http.HttpEntity<>(requestBody, headers);

            RestTemplate client = aiRestTemplate != null ? aiRestTemplate : restTemplate;
            pdfBytes = client.postForObject(url, entity, byte[].class);
            if (pdfBytes == null || pdfBytes.length == 0) {
                throw new BusinessRuleException("El microservicio WeasyPrint retornó un PDF vacío.");
            }
            log.info("PDF compilado con éxito. Tamaño: {} bytes", pdfBytes.length);
        } catch (Exception e) {
            log.error("Error al compilar HTML a PDF vía WeasyPrint: {}", e.getMessage());
            throw new BusinessRuleException("Error de comunicación con el motor de compilación PDF: " + e.getMessage());
        }

        // 4. Calcular el hash SHA-256 criptográfico para auditoría
        String sha256Hash = FileMediaUtils.sha256Hex(pdfBytes);
        log.info("Calculado hash SHA-256 del PDF: {}", sha256Hash);

        // 5. Subir el PDF resultante a AWS S3
        String draftName = borrador.getNombre();
        if (draftName == null || draftName.trim().isEmpty()) {
            draftName = "Documento_Final_" + tramiteId;
        }
        // Limpiar caracteres no permitidos en nombres de archivos
        draftName = draftName.replaceAll("[\\\\/:*?\"<>|]", "_");
        String nombreOriginal = draftName.toLowerCase().endsWith(".pdf") ? draftName : draftName + ".pdf";

        String s3Key = s3KeyBuilder.buildKey(tramite, "v1_" + nombreOriginal);

        try {
            s3StorageService.uploadFile(s3Key, pdfBytes, "application/pdf");
            log.info("PDF subido a S3 con key: {}", s3Key);
        } catch (Exception e) {
            log.error("Error al subir PDF a AWS S3: {}", e.getMessage());
            throw new BusinessRuleException("Error al almacenar el PDF en S3: " + e.getMessage());
        }

        // 6. Registrar el documento inmutable en MongoDB (colección documentos_versionado)
        DocumentoVersionado.Revision revision = DocumentoVersionado.Revision.builder()
                .version(1)
                .s3Key(s3Key)
                .s3Url(s3StorageService.generatePresignedUrl(s3Key))
                .accion(AccionDocumento.CREACION)
                .usuarioId(usuario != null ? usuario.getId() : "sistema")
                .usuarioNombre(usuario != null ? (usuario.getNombre() + " " + usuario.getApellido()) : "Sistema")
                .rolUsuario(usuario != null ? usuario.getRol() : null)
                .timestamp(Instant.now())
                .sha256Hash(sha256Hash)
                .build();

        DocumentoVersionado documento = DocumentoVersionado.builder()
                .id(finalDocId)
                .tramiteId(tramiteId)
                .tenantId(tramite.getTenantId())
                .nombreOriginal(nombreOriginal)
                .tipoMime("application/pdf")
                .tamanoBytes((long) pdfBytes.length)
                .clasificacion("GENERAL")
                .origen("COMPILACION_BORRADOR")
                .creadoPorUsuarioId(usuario != null ? usuario.getId() : null)
                .departamentoOrigenId(usuario != null ? usuario.getDepartamentoId() : null)
                .permisos(usuario != null ? permissionService.buildDefaultPermissions(usuario, "GENERAL") : new ArrayList<>())
                .versionActual(1)
                .historial(new ArrayList<>(List.of(revision)))
                .creadoEn(Instant.now())
                .actualizadoEn(Instant.now())
                .estado("ACTIVO")
                .build();

        DocumentoVersionado savedDoc = documentoRepo.save(documento);
        log.info("Documento final registrado en MongoDB con ID: {}", savedDoc.getId());
        return savedDoc;
    }

    /**
     * Registra en documentos_versionado un archivo subido previamente por /api/archivos/upload cuando tiene tramiteId.
     */
    @Transactional
    public DocumentoVersionado registrarArchivoEnRepositorio(
            String tramiteId, String nombreOriginal, String s3Key, String contentType, long tamanoBytes, Usuario usuario) {
        Tramite tramite = tramiteRepo.findById(tramiteId).orElse(null);
        if (tramite == null) {
            return null;
        }
        String resolvedMime = FileMediaUtils.resolveContentType(nombreOriginal, contentType);
        byte[] bytes = new byte[0];
        try {
            bytes = s3StorageService.downloadFile(s3Key);
        } catch (Exception ignored) {
            // Si aún no es descargable desde el repositorio configurado, omitir checksum
        }
        String sha256 = bytes.length > 0 ? FileMediaUtils.sha256Hex(bytes) : null;

        DocumentoVersionado.Revision revision = DocumentoVersionado.Revision.builder()
                .version(1)
                .s3Key(s3Key)
                .s3Url(s3StorageService.generatePresignedUrl(s3Key))
                .accion(AccionDocumento.CREACION)
                .usuarioId(usuario != null ? usuario.getId() : "sistema")
                .usuarioNombre(usuario != null ? (usuario.getNombre() + " " + usuario.getApellido()).trim() : "Sistema / Portal")
                .rolUsuario(usuario != null ? usuario.getRol() : null)
                .timestamp(Instant.now())
                .sha256Hash(sha256)
                .build();

        DocumentoVersionado doc = DocumentoVersionado.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(tramiteId)
                .tenantId(tramite.getTenantId())
                .nombreOriginal(nombreOriginal)
                .tipoMime(resolvedMime)
                .tamanoBytes(tamanoBytes)
                .clasificacion("GENERAL")
                .origen("SUBIDA_TRAMITE")
                .creadoPorUsuarioId(usuario != null ? usuario.getId() : null)
                .departamentoOrigenId(usuario != null ? usuario.getDepartamentoId() : null)
                .permisos(usuario != null ? permissionService.buildDefaultPermissions(usuario, "GENERAL") : new ArrayList<>())
                .versionActual(1)
                .historial(new ArrayList<>(List.of(revision)))
                .creadoEn(Instant.now())
                .actualizadoEn(Instant.now())
                .estado("ACTIVO")
                .build();

        return documentoRepo.save(doc);
    }

    /** Obtiene metadatos de un documento validando permisos de lectura. */
    public DocumentoVersionado obtenerDocumento(String documentoId, Usuario usuario) {
        DocumentoVersionado documento = documentoRepo.findById(documentoId)
                .orElseThrow(() -> new ResourceNotFoundException("DocumentoVersionado", "id", documentoId));
        if (!permissionService.hasPermission(documento, usuario, "READ")) {
            throw new BusinessRuleException("Acceso denegado a este documento.");
        }
        return documento;
    }

    /** Actualiza la clasificación y reglas ACL explícitas del documento. */
    @Transactional
    public DocumentoVersionado actualizarPermisos(
            String documentoId, String clasificacion, List<PermisoDocumento> permisos, Usuario usuario) {
        DocumentoVersionado documento = documentoRepo.findById(documentoId)
                .orElseThrow(() -> new ResourceNotFoundException("DocumentoVersionado", "id", documentoId));
        if (!permissionService.hasPermission(documento, usuario, "ADMIN")) {
            throw new BusinessRuleException("Acceso denegado: Se requiere permiso ADMIN sobre el documento.");
        }
        if (clasificacion != null && !clasificacion.isBlank()) {
            documento.setClasificacion(clasificacion.toUpperCase().trim());
        }
        if (permisos != null) {
            documento.setPermisos(permisos);
        }
        documento.setActualizadoEn(Instant.now());
        DocumentoVersionado saved = documentoRepo.save(documento);
        auditService.registrar(documento.getTenantId(), usuario.getId(),
                usuario.getNombre() + " " + usuario.getApellido(),
                "DOCUMENTO_PERMISOS_ACTUALIZADOS", "DocumentoVersionado", saved.getId(),
                "Clasificación=" + saved.getClasificacion() + ", reglas ACL=" + (saved.getPermisos() != null ? saved.getPermisos().size() : 0));
        return saved;
    }

    /** Devuelve los registros de auditoría (audit_log) de un documento tras validar acceso de lectura. */
    public List<AuditLog> obtenerAuditoria(String documentoId, Usuario usuario) {
        DocumentoVersionado doc = obtenerDocumento(documentoId, usuario);
        return auditLogRepo.findByEntidadAndEntidadIdOrderByTimestampDesc("DocumentoVersionado", doc.getId());
    }
}
