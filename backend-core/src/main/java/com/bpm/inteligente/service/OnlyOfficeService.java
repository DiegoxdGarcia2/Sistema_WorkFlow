package com.bpm.inteligente.service;

import com.bpm.inteligente.config.TenantContext;
import com.bpm.inteligente.domain.*;
import com.bpm.inteligente.domain.enums.AccionDocumento;
import com.bpm.inteligente.domain.enums.EstadoRegistro;
import com.bpm.inteligente.domain.enums.EstadoTramite;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.exception.ResourceNotFoundException;
import com.bpm.inteligente.repository.*;
import com.bpm.inteligente.util.FileMediaUtils;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import javax.crypto.SecretKey;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Servicio de integración con ONLYOFFICE Document Server.
 * Genera configuraciones firmadas con JWT, crea plantillas Word/Excel/PowerPoint en blanco,
 * gestiona borradores/notas unificados con fallback TipTap, y procesa callbacks con
 * aislamiento de clave de sesión (status=6 forcesave vs status=2 guardado final).
 */
@Slf4j
@Service
public class OnlyOfficeService {

    private final DocumentoVersionadoRepository documentoRepo;
    private final TramiteRepository tramiteRepo;
    private final UsuarioRepository usuarioRepo;
    private final DocumentoPermissionService permissionService;
    private final S3StorageService s3StorageService;
    private final S3KeyBuilderService s3KeyBuilder;
    private final AuditService auditService;

    @Autowired(required = false)
    private MongoTemplate mongoTemplate;

    @Autowired(required = false)
    private DocumentoBorradorRepository borradorRepo;

    @Autowired(required = false)
    private DocumentoColaborativoRepository colaborativoRepo;

    @Autowired(required = false)
    private PoliticaNegocioRepository politicaRepo;

    @Autowired(required = false)
    private RegistroActividadRepository registroRepo;

    @Autowired(required = false)
    private SubscriptionQuotaService quotaService;

    @Autowired(required = false)
    private OnlyOfficeConverterService converterService;

    @Autowired(required = false)
    @Qualifier("onlyOfficeHealthRestTemplate")
    private RestTemplate healthRestTemplate;

    @Autowired(required = false)
    private Environment springEnv;

    private final RestTemplate restTemplate = new RestTemplate();
    private final AtomicReference<HealthSnapshot> healthCache = new AtomicReference<>();

    private record HealthSnapshot(boolean reachable, Instant checkedAt, String reason) {}

    /** Constructor retrocompatible de 7 argumentos usado por OnlyOfficeServiceTest. */
    @Autowired
    public OnlyOfficeService(
            DocumentoVersionadoRepository documentoRepo,
            TramiteRepository tramiteRepo,
            UsuarioRepository usuarioRepo,
            DocumentoPermissionService permissionService,
            S3StorageService s3StorageService,
            S3KeyBuilderService s3KeyBuilder,
            AuditService auditService) {
        this.documentoRepo = documentoRepo;
        this.tramiteRepo = tramiteRepo;
        this.usuarioRepo = usuarioRepo;
        this.permissionService = permissionService;
        this.s3StorageService = s3StorageService;
        this.s3KeyBuilder = s3KeyBuilder;
        this.auditService = auditService;
    }

    @Value("${onlyoffice.enabled:true}")
    private boolean onlyOfficeEnabled;

    @Value("${onlyoffice.server-url:http://localhost:8081}")
    private String serverUrl;

    @Value("${onlyoffice.internal-server-url:http://localhost:8081}")
    private String internalServerUrl;

    @Value("${onlyoffice.jwt-secret:bpm_onlyoffice_jwt_secret_2026_super_seguro_12345}")
    private String jwtSecret;

    @Value("${onlyoffice.backend-internal-url:http://host.docker.internal:8080}")
    private String backendInternalUrl;

    @PostConstruct
    public void validateProdSecret() {
        if (springEnv != null && Arrays.asList(springEnv.getActiveProfiles()).contains("prod") && onlyOfficeEnabled) {
            if (jwtSecret == null || jwtSecret.isBlank()
                    || "onlyoffice_dev_secret_local".equals(jwtSecret)
                    || "bpm_onlyoffice_jwt_secret_2026_super_seguro_12345".equals(jwtSecret)) {
                throw new IllegalStateException("ONLYOFFICE_JWT_SECRET debe configurarse de forma segura en perfil prod.");
            }
        }
    }

    public boolean isEnabled() {
        return onlyOfficeEnabled;
    }

    public String getServerUrl() {
        return serverUrl;
    }

    public boolean isServerAvailable() {
        return checkHealth().reachable();
    }

    public Map<String, Object> getStatusMap() {
        HealthSnapshot snap = checkHealth();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("enabled", onlyOfficeEnabled);
        res.put("reachable", snap.reachable());
        res.put("available", snap.reachable());
        res.put("onlyofficeAvailable", snap.reachable());
        res.put("fallbackToTiptap", !snap.reachable());
        res.put("serverUrl", serverUrl != null ? serverUrl : "");
        res.put("checkedAt", snap.checkedAt().toString());
        res.put("reason", snap.reason());
        return res;
    }

    private HealthSnapshot checkHealth() {
        if (!onlyOfficeEnabled) {
            return new HealthSnapshot(false, Instant.now(), "ONLYOFFICE_DISABLED");
        }
        HealthSnapshot cached = healthCache.get();
        Instant now = Instant.now();
        if (cached != null && Duration.between(cached.checkedAt(), now).getSeconds() < 15) {
            return cached;
        }
        String base = stripTrailingSlash(internalServerUrl != null && !internalServerUrl.isBlank() ? internalServerUrl : serverUrl);
        if (base.isBlank()) {
            HealthSnapshot snap = new HealthSnapshot(false, now, "ONLYOFFICE_URL_EMPTY");
            healthCache.set(snap);
            return snap;
        }
        try {
            RestTemplate rt = healthRestTemplate != null ? healthRestTemplate : createDefaultHealthRestTemplate();
            ResponseEntity<String> resp = rt.getForEntity(base + "/healthcheck", String.class);
            boolean ok = resp.getStatusCode().is2xxSuccessful()
                    && (resp.getBody() == null || resp.getBody().trim().equalsIgnoreCase("true") || resp.getBody().isBlank());
            HealthSnapshot snap = new HealthSnapshot(ok, now, ok ? null : "HEALTHCHECK_FALSE");
            healthCache.set(snap);
            return snap;
        } catch (Exception e) {
            HealthSnapshot snap = new HealthSnapshot(false, now, "ONLYOFFICE_UNREACHABLE: " + e.getMessage());
            healthCache.set(snap);
            return snap;
        }
    }

    private RestTemplate createDefaultHealthRestTemplate() {
        org.springframework.http.client.SimpleClientHttpRequestFactory rf = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(1500);
        rf.setReadTimeout(2000);
        return new RestTemplate(rf);
    }

    /**
     * Genera la configuración completa de ONLYOFFICE DocsAPI firmada con JWT HS256.
     */
    public Map<String, Object> buildEditorConfig(String documentoId, Usuario usuario) {
        DocumentoVersionado doc = documentoRepo.findById(documentoId)
                .orElseThrow(() -> new ResourceNotFoundException("DocumentoVersionado", "id", documentoId));

        String currentTenant = TenantContext.getCurrentTenant();
        if (currentTenant != null && !Objects.equals(currentTenant, doc.getTenantId())) {
            throw new AccessDeniedException("Acceso denegado: El documento pertenece a otro tenant.");
        }
        if (!permissionService.hasPermission(doc, usuario, "READ")) {
            throw new BusinessRuleException("Acceso denegado: No tienes permisos para abrir este documento.");
        }

        String documentType = FileMediaUtils.getOnlyOfficeDocumentType(doc.getNombreOriginal());
        if (documentType == null) {
            throw new BusinessRuleException("El formato del archivo no es editable/visualizable con ONLYOFFICE: " + doc.getNombreOriginal());
        }

        String fileType = FileMediaUtils.getExtension(doc.getNombreOriginal());
        boolean isPdf = "pdf".equals(fileType);
        boolean canWrite = !isPdf && permissionService.hasPermission(doc, usuario, "WRITE");

        String key = resolveOrAssignSessionKey(doc);
        String baseInternal = stripTrailingSlash(backendInternalUrl);
        String downloadUrl = baseInternal + "/api/onlyoffice/download/" + doc.getId();
        String callbackUrl = baseInternal + "/api/onlyoffice/callback?docId=" + doc.getId();

        Map<String, Object> permissions = new LinkedHashMap<>();
        permissions.put("edit", canWrite);
        permissions.put("download", true);
        permissions.put("print", true);
        permissions.put("review", canWrite);
        permissions.put("comment", true);

        Map<String, Object> document = new LinkedHashMap<>();
        document.put("fileType", fileType);
        document.put("key", key);
        document.put("title", doc.getNombreOriginal());
        document.put("url", downloadUrl);
        document.put("permissions", permissions);

        String fullName = ((usuario.getNombre() != null ? usuario.getNombre() : "") + " " +
                (usuario.getApellido() != null ? usuario.getApellido() : "")).trim();
        if (fullName.isEmpty()) fullName = usuario.getEmail();

        Map<String, Object> user = new LinkedHashMap<>();
        user.put("id", usuario.getId());
        user.put("name", fullName);

        Map<String, Object> customization = new LinkedHashMap<>();
        customization.put("autosave", true);
        customization.put("forcesave", true);
        customization.put("comments", true);
        customization.put("compactHeader", false);

        Map<String, Object> editorConfig = new LinkedHashMap<>();
        editorConfig.put("callbackUrl", callbackUrl);
        editorConfig.put("lang", "es");
        editorConfig.put("mode", canWrite ? "edit" : "view");
        editorConfig.put("user", user);
        editorConfig.put("customization", customization);

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("document", document);
        config.put("documentType", isPdf ? "word" : documentType);
        config.put("editorConfig", editorConfig);
        config.put("height", "100%");
        config.put("width", "100%");

        Instant now = Instant.now();
        String token = Jwts.builder()
                .claims(config)
                .claim("docId", doc.getId())
                .claim("canWrite", canWrite)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(Duration.ofHours(2))))
                .signWith(getSigningKey())
                .compact();
        config.put("token", token);

        auditService.registrar(doc.getTenantId(), usuario.getId(), fullName,
                "ONLYOFFICE_ABRIR", "DocumentoVersionado", doc.getId(),
                "Abierto en ONLYOFFICE modo=" + (canWrite ? "edit" : "view") + " (v" + doc.getVersionActual() + ")");

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("enabled", onlyOfficeEnabled);
        response.put("serverUrl", serverUrl);
        response.put("config", config);
        response.put("documentoId", doc.getId());
        response.put("tramiteId", doc.getTramiteId());
        response.put("nombreOriginal", doc.getNombreOriginal());
        response.put("versionActual", doc.getVersionActual());
        response.put("readOnly", !canWrite);
        response.put("clasificacion", doc.getClasificacion() != null ? doc.getClasificacion() : "GENERAL");
        response.put("effectiveLevel", permissionService.getEffectiveLevel(doc, usuario));
        return response;
    }

    /**
     * Valida la firma JWT emitida por ONLYOFFICE en el header Authorization o campo token del body.
     */
    public boolean validateOnlyOfficeToken(String authHeader, String bodyToken) {
        return validateOnlyOfficeToken(authHeader, bodyToken, null, false);
    }

    /**
     * Valida la firma JWT emitida por ONLYOFFICE, su expiración, vinculación al documento esperado
     * y permiso de escritura cuando corresponda.
     */
    public boolean validateOnlyOfficeToken(String authHeader, String bodyToken, String expectedDocId, boolean requireWrite) {
        String token = null;
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            token = authHeader.substring(7).trim();
        } else if (bodyToken != null && !bodyToken.isBlank()) {
            token = bodyToken.trim();
        }
        if (token == null || token.isBlank()) {
            return false;
        }
        try {
            Claims claims = Jwts.parser().verifyWith(getSigningKey()).build().parseSignedClaims(token).getPayload();
            if (expectedDocId != null && !expectedDocId.isBlank() && !matchesExpectedDocId(claims, expectedDocId)) {
                log.warn("Token JWT de ONLYOFFICE no coincide con documento esperado {}", expectedDocId);
                return false;
            }
            if (requireWrite && !hasWriteClaim(claims)) {
                log.warn("Token JWT de ONLYOFFICE sin permiso de escritura para documento {}", expectedDocId);
                return false;
            }
            return true;
        } catch (Exception e) {
            log.warn("Token JWT de ONLYOFFICE inválido: {}", e.getMessage());
            return false;
        }
    }

    private boolean matchesExpectedDocId(Claims claims, String expectedDocId) {
        Object claimDocId = claims.get("docId");
        if (claimDocId != null && !claimDocId.toString().isBlank()) {
            return expectedDocId.equals(claimDocId.toString());
        }
        Object docObj = claims.get("document");
        if (docObj instanceof Map<?, ?> docMap && docMap.get("url") != null) {
            return docMap.get("url").toString().endsWith("/" + expectedDocId);
        }
        Object payloadObj = claims.get("payload");
        if (payloadObj instanceof Map<?, ?> payloadMap && payloadMap.get("key") != null) {
            return expectedDocId.equals(extractDocumentoIdFromKey(payloadMap.get("key").toString()));
        }
        Object keyObj = claims.get("key");
        if (keyObj != null) {
            return expectedDocId.equals(extractDocumentoIdFromKey(keyObj.toString()));
        }
        return false;
    }

    private boolean hasWriteClaim(Claims claims) {
        if (claims.containsKey("canWrite")) {
            return Boolean.TRUE.equals(claims.get("canWrite", Boolean.class));
        }
        Object docObj = claims.get("document");
        if (docObj instanceof Map<?, ?> docMap && docMap.get("permissions") instanceof Map<?, ?> perms) {
            return Boolean.TRUE.equals(perms.get("edit"));
        }
        return claims.get("payload") instanceof Map<?, ?> || claims.containsKey("key");
    }

    /**
     * Descarga los bytes actuales del documento para entregarlos a ONLYOFFICE Document Server.
     */
    public DocumentPayload downloadForOnlyOffice(String documentoId) {
        DocumentoVersionado doc = documentoRepo.findById(documentoId)
                .orElseThrow(() -> new ResourceNotFoundException("DocumentoVersionado", "id", documentoId));

        String mime = FileMediaUtils.resolveContentType(doc.getNombreOriginal(), doc.getTipoMime());
        byte[] bytes = null;
        if (doc.getLastForcesaveS3Key() != null && !doc.getLastForcesaveS3Key().isBlank()
                && s3StorageService.objectExists(doc.getLastForcesaveS3Key())) {
            try {
                bytes = s3StorageService.downloadFile(doc.getLastForcesaveS3Key());
            } catch (Exception ignored) {
                bytes = null;
            }
        }
        DocumentoVersionado.Revision revision = resolveLatestRevision(doc);
        if (bytes == null && revision != null && revision.getS3Key() != null && s3StorageService.objectExists(revision.getS3Key())) {
            try {
                bytes = s3StorageService.downloadFile(revision.getS3Key());
            } catch (Exception ignored) {
                bytes = null;
            }
        }
        if (bytes == null) {
            // Materializar en S3 documentos semilla cuyo binario aún no existía físicamente en el bucket
            String ext = FileMediaUtils.getExtension(doc.getNombreOriginal());
            if ("docx".equals(ext) || "doc".equals(ext)) {
                bytes = createBlankWordBytes(doc.getNombreOriginal());
            } else if ("xlsx".equals(ext) || "xls".equals(ext)) {
                bytes = createBlankExcelBytes(doc.getNombreOriginal());
            } else if ("pptx".equals(ext) || "ppt".equals(ext)) {
                bytes = createBlankPowerPointBytes(doc.getNombreOriginal());
            }

            if (bytes != null && bytes.length > 0) {
                String targetKey = (revision != null && revision.getS3Key() != null && !revision.getS3Key().isBlank())
                        ? revision.getS3Key()
                        : s3KeyBuilder.buildGeneralKey(doc.getTenantId(), "onlyoffice", "v1_" + doc.getNombreOriginal());
                s3StorageService.uploadFile(targetKey, bytes, mime);
                String sha256 = FileMediaUtils.sha256Hex(bytes);
                if (revision != null) {
                    revision.setS3Key(targetKey);
                    revision.setS3Url(s3StorageService.generatePresignedUrl(targetKey));
                    revision.setSha256Hash(sha256);
                } else {
                    doc.setHistorial(new ArrayList<>(List.of(DocumentoVersionado.Revision.builder()
                            .version(1)
                            .s3Key(targetKey)
                            .s3Url(s3StorageService.generatePresignedUrl(targetKey))
                            .accion(AccionDocumento.CREACION)
                            .usuarioId("sistema")
                            .usuarioNombre("Sistema SmartFlow")
                            .timestamp(Instant.now())
                            .sha256Hash(sha256)
                            .build())));
                    doc.setVersionActual(1);
                }
                doc.setTipoMime(mime);
                doc.setTamanoBytes((long) bytes.length);
                doc.setActualizadoEn(Instant.now());
                documentoRepo.save(doc);
                log.info("Materializado y subido a S3 documento Office {} en key: {}", doc.getId(), targetKey);
            }
        }

        if (bytes == null || bytes.length == 0) {
            throw new ResourceNotFoundException("Archivo físico", "documentoId", documentoId);
        }

        return new DocumentPayload(doc.getNombreOriginal(), mime, bytes);
    }

    /**
     * Procesa el webhook callback de ONLYOFFICE (status=2 guardar al cerrar, status=6 forcesave, status=4 cerrado sin cambios).
     * Mantiene estable activeSessionKey durante forcesave (status=6) para no romper co-editores activos.
     */
    @Transactional
    public void processCallback(Map<String, Object> body, String docIdParam) {
        if (body == null || body.get("status") == null) {
            return;
        }
        int status = ((Number) body.get("status")).intValue();
        String key = body.get("key") != null ? body.get("key").toString() : "";
        log.info("ONLYOFFICE Callback recibido -> status={}, key={}, docIdParam={}", status, key, docIdParam);

        String documentoId = (docIdParam != null && !docIdParam.isBlank())
                ? docIdParam
                : extractDocumentoIdFromKey(key);

        if (status == 4) {
            clearSessionKey(documentoId);
            return;
        }
        if (status != 2 && status != 6) {
            return;
        }

        String downloadUrl = body.get("url") != null ? body.get("url").toString() : null;
        if (downloadUrl == null || downloadUrl.isBlank()) {
            log.warn("ONLYOFFICE Callback status={} sin URL de descarga.", status);
            return;
        }
        validateCallbackDownloadUrl(downloadUrl);

        DocumentoVersionado doc = documentoRepo.findById(documentoId).orElse(null);
        if (doc == null) {
            log.error("DocumentoVersionado no encontrado para callback ONLYOFFICE id={}", documentoId);
            return;
        }

        byte[] newBytes = fetchCallbackBytes(downloadUrl);
        if (newBytes == null || newBytes.length == 0) {
            throw new RuntimeException("No se recibieron bytes válidos desde ONLYOFFICE callback url.");
        }

        if (quotaService != null) {
            quotaService.validarSubidaStorage(doc.getTenantId(), newBytes.length);
        }

        String mime = FileMediaUtils.resolveContentType(doc.getNombreOriginal(), doc.getTipoMime());
        String sha256 = FileMediaUtils.sha256Hex(newBytes);
        Usuario editor = resolveCallbackUser(body);
        String editorId = editor != null ? editor.getId() : "onlyoffice-colaborativo";
        String editorNombre = editor != null
                ? (editor.getNombre() + " " + (editor.getApellido() != null ? editor.getApellido() : "")).trim()
                : "Editor Colaborativo ONLYOFFICE";
        Tramite tramite = doc.getTramiteId() != null ? tramiteRepo.findById(doc.getTramiteId()).orElse(null) : null;

        if (status == 6) {
            String forceFilename = "forcesave_v" + doc.getVersionActual() + "_" + System.currentTimeMillis() + "_" + doc.getNombreOriginal();
            String forceKey = tramite != null
                    ? s3KeyBuilder.buildKey(tramite, forceFilename)
                    : s3KeyBuilder.buildGeneralKey(doc.getTenantId(), "onlyoffice_forcesave", forceFilename);
            s3StorageService.uploadFile(forceKey, newBytes, mime);
            doc.setLastForcesaveS3Key(forceKey);
            doc.setLastForcesaveAt(Instant.now());
            doc.setTamanoBytes((long) newBytes.length);
            doc.setActualizadoEn(Instant.now());
            documentoRepo.save(doc);

            syncOfficeBytesBackToBorrador(doc, newBytes, editorNombre);
            auditService.registrar(doc.getTenantId(), editorId, editorNombre,
                    "ONLYOFFICE_FORCESAVE", "DocumentoVersionado", doc.getId(),
                    "Forcesave v" + doc.getVersionActual() + " (" + newBytes.length + " bytes, SHA-256: " + sha256.substring(0, 12) + "...)");
            return;
        }

        int nuevaVersion = bumpVersionAtomically(doc);
        String versionedFilename = "v" + nuevaVersion + "_" + doc.getNombreOriginal();
        String newS3Key = tramite != null
                ? s3KeyBuilder.buildKey(tramite, versionedFilename)
                : s3KeyBuilder.buildGeneralKey(doc.getTenantId(), "onlyoffice", versionedFilename);

        s3StorageService.uploadFile(newS3Key, newBytes, mime);

        DocumentoVersionado.Revision revision = DocumentoVersionado.Revision.builder()
                .version(nuevaVersion)
                .s3Key(newS3Key)
                .s3Url(s3StorageService.generatePresignedUrl(newS3Key))
                .accion(AccionDocumento.MODIFICACION)
                .usuarioId(editorId)
                .usuarioNombre(editorNombre)
                .rolUsuario(editor != null ? editor.getRol() : null)
                .timestamp(Instant.now())
                .sha256Hash(sha256)
                .build();

        if (doc.getHistorial() == null) {
            doc.setHistorial(new ArrayList<>());
        }
        doc.getHistorial().add(revision);
        doc.setVersionActual(nuevaVersion);
        doc.setActiveSessionKey(null);
        doc.setLastForcesaveS3Key(null);
        doc.setTipoMime(mime);
        doc.setTamanoBytes((long) newBytes.length);
        doc.setActualizadoEn(Instant.now());
        documentoRepo.save(doc);

        syncOfficeBytesBackToBorrador(doc, newBytes, editorNombre);

        auditService.registrar(doc.getTenantId(), editorId, editorNombre,
                "ONLYOFFICE_GUARDADO", "DocumentoVersionado", doc.getId(),
                "Guardada versión v" + nuevaVersion + " (" + newBytes.length + " bytes, SHA-256: " + sha256.substring(0, 12) + "...)");
        log.info("Documento {} actualizado a v{} vía ONLYOFFICE.", doc.getId(), nuevaVersion);
    }

    /**
     * Crea un archivo Office en blanco (.docx, .xlsx o .pptx) y lo registra en documentos_versionado.
     */
    @Transactional
    public DocumentoVersionado createBlankDocument(
            String tipo, String nombreSolicitado, String tramiteId, String clasificacion, Usuario usuario) {

        String normalizedType = tipo != null ? tipo.toLowerCase().trim() : "word";
        String ext;
        byte[] content;
        String baseName = (nombreSolicitado != null && !nombreSolicitado.isBlank())
                ? nombreSolicitado.trim()
                : switch (normalizedType) {
                    case "excel", "cell", "xlsx" -> "Hoja_Calculo";
                    case "powerpoint", "slide", "pptx" -> "Presentacion";
                    default -> "Documento";
                };

        switch (normalizedType) {
            case "excel", "cell", "xlsx" -> {
                ext = ".xlsx";
                String finalName = ensureExtension(baseName, ext);
                content = createBlankExcelBytes(finalName);
                baseName = finalName;
            }
            case "powerpoint", "slide", "pptx" -> {
                ext = ".pptx";
                String finalName = ensureExtension(baseName, ext);
                content = createBlankPowerPointBytes(finalName);
                baseName = finalName;
            }
            default -> {
                ext = ".docx";
                String finalName = ensureExtension(baseName, ext);
                content = createBlankWordBytes(finalName);
                baseName = finalName;
            }
        }

        Tramite tramite = (tramiteId != null && !tramiteId.isBlank())
                ? tramiteRepo.findById(tramiteId)
                .orElseThrow(() -> new ResourceNotFoundException("Tramite", "id", tramiteId))
                : null;

        if (tramite != null && !Objects.equals(tramite.getTenantId(), usuario.getTenantId())) {
            throw new BusinessRuleException("Acceso denegado: El trámite pertenece a otro tenant.");
        }

        String tenantId = tramite != null ? tramite.getTenantId() : usuario.getTenantId();
        String safeClasificacion = (clasificacion != null && !clasificacion.isBlank())
                ? clasificacion.toUpperCase().trim() : "GENERAL";

        String s3Key = tramite != null
                ? s3KeyBuilder.buildKey(tramite, "v1_" + baseName)
                : s3KeyBuilder.buildGeneralKey(tenantId, "onlyoffice", "v1_" + UUID.randomUUID().toString().substring(0, 6) + "_" + baseName);

        if (quotaService != null) {
            quotaService.validarSubidaStorage(tenantId, content.length);
        }

        String mime = FileMediaUtils.resolveContentType(baseName, null);
        s3StorageService.uploadFile(s3Key, content, mime);
        String sha256 = FileMediaUtils.sha256Hex(content);
        String creatorName = (usuario.getNombre() + " " + (usuario.getApellido() != null ? usuario.getApellido() : "")).trim();

        DocumentoVersionado.Revision revision = DocumentoVersionado.Revision.builder()
                .version(1)
                .s3Key(s3Key)
                .s3Url(s3StorageService.generatePresignedUrl(s3Key))
                .accion(AccionDocumento.CREACION)
                .usuarioId(usuario.getId())
                .usuarioNombre(creatorName)
                .rolUsuario(usuario.getRol())
                .timestamp(Instant.now())
                .sha256Hash(sha256)
                .build();

        DocumentoVersionado doc = DocumentoVersionado.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(tramite != null ? tramite.getId() : null)
                .tenantId(tenantId)
                .nombreOriginal(baseName)
                .tipoMime(mime)
                .tamanoBytes((long) content.length)
                .clasificacion(safeClasificacion)
                .origen("ONLYOFFICE")
                .creadoPorUsuarioId(usuario.getId())
                .departamentoOrigenId(usuario.getDepartamentoId())
                .permisos(permissionService.buildDefaultPermissions(usuario, safeClasificacion))
                .versionActual(1)
                .historial(new ArrayList<>(List.of(revision)))
                .creadoEn(Instant.now())
                .actualizadoEn(Instant.now())
                .estado("ACTIVO")
                .build();

        DocumentoVersionado saved = documentoRepo.save(doc);
        auditService.registrar(tenantId, usuario.getId(), creatorName,
                "ONLYOFFICE_DOCUMENTO_CREADO", "DocumentoVersionado", saved.getId(),
                "Creado documento " + baseName + " (" + ext + ") vía ONLYOFFICE");
        return saved;
    }

    public byte[] createBlankWordBytes(String title) {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFParagraph p = doc.createParagraph();
            XWPFRun run = p.createRun();
            run.setBold(true);
            run.setFontSize(14);
            run.setText(title != null ? title.replaceFirst("\\.[^.]+$", "") : "Nuevo Documento");
            doc.createParagraph().createRun().setText("");
            doc.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("Error generando plantilla Word (.docx): " + e.getMessage(), e);
        }
    }

    public byte[] createBlankExcelBytes(String title) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSSFSheet sheet = wb.createSheet("Datos");
            XSSFRow header = sheet.createRow(0);
            header.createCell(0).setCellValue(title != null ? title.replaceFirst("\\.[^.]+$", "") : "Hoja de Trabajo");
            sheet.createRow(1).createCell(0).setCellValue("");
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("Error generando plantilla Excel (.xlsx): " + e.getMessage(), e);
        }
    }

    public byte[] createBlankPowerPointBytes(String title) {
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSLFSlide slide = ppt.createSlide();
            var box = slide.createTextBox();
            box.setAnchor(new java.awt.Rectangle(60, 80, 600, 120));
            box.setText(title != null ? title.replaceFirst("\\.[^.]+$", "") : "Nueva Presentación");
            ppt.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("Error generando plantilla PowerPoint (.pptx): " + e.getMessage(), e);
        }
    }

    private byte[] fetchCallbackBytes(String callbackUrl) {
        try {
            return restTemplate.getForObject(callbackUrl, byte[].class);
        } catch (Exception primaryError) {
            if (internalServerUrl != null && !internalServerUrl.isBlank()) {
                try {
                    URI original = URI.create(callbackUrl);
                    URI rewrittenBase = URI.create(stripTrailingSlash(internalServerUrl));
                    String fallbackUrl = rewrittenBase.toString()
                            + (original.getRawPath() != null ? original.getRawPath() : "")
                            + (original.getRawQuery() != null ? "?" + original.getRawQuery() : "");
                    log.info("Reintentando descarga callback ONLYOFFICE vía URL interna: {}", fallbackUrl);
                    return restTemplate.getForObject(fallbackUrl, byte[].class);
                } catch (Exception ignored) {
                    throw new RuntimeException("Error descargando archivo desde ONLYOFFICE: " + primaryError.getMessage(), primaryError);
                }
            }
            throw new RuntimeException("Error descargando archivo desde ONLYOFFICE: " + primaryError.getMessage(), primaryError);
        }
    }

    private Usuario resolveCallbackUser(Map<String, Object> body) {
        Object usersObj = body.get("users");
        if (usersObj instanceof List<?> list && !list.isEmpty() && list.get(0) != null) {
            String firstUserId = list.get(0).toString();
            return usuarioRepo.findById(firstUserId).orElse(null);
        }
        return null;
    }

    private DocumentoVersionado.Revision resolveLatestRevision(DocumentoVersionado doc) {
        if (doc.getHistorial() == null || doc.getHistorial().isEmpty()) {
            return null;
        }
        return doc.getHistorial().stream()
                .filter(r -> r.getVersion() == doc.getVersionActual())
                .findFirst()
                .orElse(doc.getHistorial().get(doc.getHistorial().size() - 1));
    }

    public String extractDocumentoIdFromKey(String key) {
        if (key == null) return "";
        int vIdx = key.indexOf("-v");
        return vIdx > 0 ? key.substring(0, vIdx) : key;
    }

    private String resolveOrAssignSessionKey(DocumentoVersionado doc) {
        if (doc.getActiveSessionKey() != null && !doc.getActiveSessionKey().isBlank()) {
            return doc.getActiveSessionKey();
        }
        if (mongoTemplate == null) {
            return doc.getId() + "-v" + doc.getVersionActual();
        }
        String candidate = doc.getId() + "-v" + doc.getVersionActual() + "-" + UUID.randomUUID().toString().substring(0, 8);
        try {
            Query q = Query.query(new Criteria().andOperator(
                    Criteria.where("_id").is(doc.getId()),
                    new Criteria().orOperator(
                            Criteria.where("activeSessionKey").is(null),
                            Criteria.where("activeSessionKey").is("")
                    )
            ));
            Update u = new Update().set("activeSessionKey", candidate);
            DocumentoVersionado updated = mongoTemplate.findAndModify(
                    q, u, FindAndModifyOptions.options().returnNew(true), DocumentoVersionado.class);
            if (updated != null && updated.getActiveSessionKey() != null) {
                return updated.getActiveSessionKey();
            }
            DocumentoVersionado fresh = documentoRepo.findById(doc.getId()).orElse(doc);
            if (fresh.getActiveSessionKey() != null && !fresh.getActiveSessionKey().isBlank()) {
                return fresh.getActiveSessionKey();
            }
        } catch (Exception ignored) {}
        return candidate;
    }

    private int bumpVersionAtomically(DocumentoVersionado doc) {
        if (mongoTemplate == null) {
            return doc.getVersionActual() + 1;
        }
        try {
            Query q = Query.query(Criteria.where("_id").is(doc.getId()));
            Update u = new Update().inc("versionActual", 1).unset("activeSessionKey").unset("lastForcesaveS3Key");
            DocumentoVersionado updated = mongoTemplate.findAndModify(
                    q, u, FindAndModifyOptions.options().returnNew(true), DocumentoVersionado.class);
            if (updated != null) {
                return updated.getVersionActual();
            }
        } catch (Exception ignored) {}
        return doc.getVersionActual() + 1;
    }

    private void clearSessionKey(String documentoId) {
        if (documentoId == null || documentoId.isBlank()) return;
        if (mongoTemplate != null) {
            try {
                mongoTemplate.updateFirst(
                        Query.query(Criteria.where("_id").is(documentoId)),
                        new Update().unset("activeSessionKey"),
                        DocumentoVersionado.class);
                return;
            } catch (Exception ignored) {}
        }
        documentoRepo.findById(documentoId).ifPresent(d -> {
            d.setActiveSessionKey(null);
            documentoRepo.save(d);
        });
    }

    private void validateCallbackDownloadUrl(String downloadUrl) {
        try {
            URI cbUri = URI.create(downloadUrl.trim());
            String cbHost = cbUri.getHost() != null ? cbUri.getHost().toLowerCase(Locale.ROOT) : "";
            Set<String> allowedHosts = new HashSet<>();
            for (String candidate : Arrays.asList(serverUrl, internalServerUrl)) {
                if (candidate != null && !candidate.isBlank()) {
                    try {
                        URI u = URI.create(candidate.trim());
                        if (u.getHost() != null) allowedHosts.add(u.getHost().toLowerCase(Locale.ROOT));
                    } catch (Exception ignored) {}
                }
            }
            if (!allowedHosts.isEmpty() && !allowedHosts.contains(cbHost)) {
                throw new BusinessRuleException("URL de callback ONLYOFFICE no autorizada (host mismatch): " + cbHost);
            }
        } catch (BusinessRuleException bre) {
            throw bre;
        } catch (Exception e) {
            throw new BusinessRuleException("URL de callback ONLYOFFICE inválida.");
        }
    }

    private void syncOfficeBytesBackToBorrador(DocumentoVersionado doc, byte[] docxBytes, String editorNombre) {
        if (borradorRepo == null || converterService == null || doc.getTramiteId() == null) return;
        if (!"ONLYOFFICE_BORRADOR".equals(doc.getOrigen())) return;
        try {
            String html = converterService.docxBytesToSanitizedHtml(docxBytes);
            if (html != null && !html.isBlank()) {
                borradorRepo.findByTramiteId(doc.getTramiteId()).ifPresent(b -> {
                    if (!b.isArchivado()) {
                        b.setContenidoHtml(html);
                        b.setOnlyOfficeDocId(doc.getId());
                        b.setModificadoPor(editorNombre);
                        b.setActualizadoEn(Instant.now());
                        borradorRepo.save(b);
                    }
                });
            }
        } catch (Exception e) {
            log.debug("No se pudo sincronizar .docx -> borrador HTML: {}", e.getMessage());
        }
    }

    /**
     * Flujo unificado para abrir/crear el borrador .docx de un trámite en ONLYOFFICE (o señalar fallback TipTap).
     */
    @Transactional
    public Map<String, Object> openOrCreateBorradorOffice(String tramiteId, Usuario usuario) {
        Tramite tramite = tramiteRepo.findById(tramiteId)
                .orElseThrow(() -> new ResourceNotFoundException("Tramite", "id", tramiteId));

        if (!Objects.equals(tramite.getTenantId(), usuario.getTenantId())) {
            throw new AccessDeniedException("Acceso denegado: El trámite pertenece a otro tenant.");
        }
        if (usuario.getRol() == RolUsuario.CLIENTE && !Objects.equals(tramite.getClienteId(), usuario.getClienteId())) {
            throw new AccessDeniedException("Acceso denegado al borrador de este trámite.");
        }

        HealthSnapshot health = checkHealth();
        DocumentoBorrador borrador = null;
        if (borradorRepo != null) {
            borrador = borradorRepo.findByTramiteId(tramiteId).orElse(null);
            if (borrador == null) {
                String politicaNombre = politicaRepo != null
                        ? politicaRepo.findById(tramite.getPoliticaId()).map(PoliticaNegocio::getNombre).orElse("Trámite BPM")
                        : "Trámite BPM";
                String cliNombre = tramite.getClienteNombre() != null && !tramite.getClienteNombre().isBlank()
                        ? tramite.getClienteNombre() : "Solicitante";
                String templateHtml = String.format(
                        "<h1>Borrador de Trámite: %s</h1><p><strong>Cliente:</strong> %s</p><p><strong>Código:</strong> %s</p><p>Redacte el documento oficial del expediente aquí.</p>",
                        politicaNombre, cliNombre, tramite.getCodigoSeguimiento() != null ? tramite.getCodigoSeguimiento() : tramiteId);
                borrador = borradorRepo.save(DocumentoBorrador.builder()
                        .tramiteId(tramiteId)
                        .tenantId(tramite.getTenantId())
                        .contenidoHtml(templateHtml)
                        .estadoBinarioYjs(new byte[0])
                        .actualizadoEn(Instant.now())
                        .modificadoPor((usuario.getNombre() + " " + (usuario.getApellido() != null ? usuario.getApellido() : "")).trim())
                        .archivado(false)
                        .build());
            }
        }

        if (!health.reachable()) {
            Map<String, Object> fallbackRes = new LinkedHashMap<>();
            fallbackRes.put("onlyofficeAvailable", false);
            fallbackRes.put("reachable", false);
            fallbackRes.put("fallbackToTiptap", true);
            fallbackRes.put("serverUrl", serverUrl != null ? serverUrl : "");
            fallbackRes.put("documentoId", borrador != null ? borrador.getOnlyOfficeDocId() : null);
            fallbackRes.put("reason", health.reason());
            return fallbackRes;
        }

        if (borrador != null && borrador.getOnlyOfficeDocId() != null && !borrador.getOnlyOfficeDocId().isBlank()) {
            DocumentoVersionado existing = documentoRepo.findById(borrador.getOnlyOfficeDocId()).orElse(null);
            if (existing != null && !"ELIMINADO".equalsIgnoreCase(existing.getEstado())) {
                return Map.of(
                        "onlyofficeAvailable", true,
                        "reachable", true,
                        "fallbackToTiptap", false,
                        "serverUrl", serverUrl != null ? serverUrl : "",
                        "documentoId", existing.getId(),
                        "nombre", existing.getNombreOriginal(),
                        "versionActual", existing.getVersionActual(),
                        "createdFromBorrador", false
                );
            }
        }

        String title = (borrador != null ? borrador.getNombre() : "Borrador_" + tramiteId);
        String filename = ensureExtension(title.replaceAll("\\s+", "_"), ".docx");
        byte[] content = converterService != null && borrador != null
                ? converterService.htmlToDocxBytes(title, borrador.getContenidoHtml())
                : createBlankWordBytes(title);

        if (quotaService != null) {
            quotaService.validarSubidaStorage(tramite.getTenantId(), content.length);
        }

        String s3Key = s3KeyBuilder.buildKey(tramite, "v1_" + filename);
        String mime = FileMediaUtils.resolveContentType(filename, null);
        s3StorageService.uploadFile(s3Key, content, mime);
        String sha256 = FileMediaUtils.sha256Hex(content);
        String creatorName = (usuario.getNombre() + " " + (usuario.getApellido() != null ? usuario.getApellido() : "")).trim();

        DocumentoVersionado.Revision rev = DocumentoVersionado.Revision.builder()
                .version(1).s3Key(s3Key).s3Url(s3StorageService.generatePresignedUrl(s3Key))
                .accion(AccionDocumento.CREACION).usuarioId(usuario.getId()).usuarioNombre(creatorName)
                .rolUsuario(usuario.getRol()).timestamp(Instant.now()).sha256Hash(sha256).build();

        DocumentoVersionado doc = documentoRepo.save(DocumentoVersionado.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(tramiteId)
                .tenantId(tramite.getTenantId())
                .nombreOriginal(filename)
                .tipoMime(mime)
                .tamanoBytes((long) content.length)
                .clasificacion("GENERAL")
                .origen("ONLYOFFICE_BORRADOR")
                .creadoPorUsuarioId(usuario.getId())
                .departamentoOrigenId(usuario.getDepartamentoId())
                .permisos(permissionService.buildDefaultPermissions(usuario, "GENERAL"))
                .versionActual(1)
                .historial(new ArrayList<>(List.of(rev)))
                .creadoEn(Instant.now())
                .actualizadoEn(Instant.now())
                .estado("ACTIVO")
                .build());

        if (borrador != null) {
            borrador.setOnlyOfficeDocId(doc.getId());
            borradorRepo.save(borrador);
        }

        return Map.of(
                "onlyofficeAvailable", true,
                "reachable", true,
                "fallbackToTiptap", false,
                "serverUrl", serverUrl != null ? serverUrl : "",
                "documentoId", doc.getId(),
                "nombre", doc.getNombreOriginal(),
                "versionActual", 1,
                "createdFromBorrador", true
        );
    }

    /**
     * Flujo unificado para abrir/migrar la Nota Colaborativa de departamento de un documento en ONLYOFFICE.
     */
    @Transactional
    public Map<String, Object> openOrCreateNotaOffice(String documentoId, Usuario usuario) {
        DocumentoVersionado baseDoc = documentoRepo.findById(documentoId)
                .orElseThrow(() -> new ResourceNotFoundException("DocumentoVersionado", "id", documentoId));
        if (!Objects.equals(baseDoc.getTenantId(), usuario.getTenantId())) {
            throw new AccessDeniedException("Acceso denegado: El documento pertenece a otro tenant.");
        }
        if (!permissionService.hasPermission(baseDoc, usuario, "READ")) {
            throw new AccessDeniedException("No tiene permisos sobre este documento.");
        }

        String deptoId = (usuario.getDepartamentoId() != null && !usuario.getDepartamentoId().isBlank())
                ? usuario.getDepartamentoId() : "general";
        String lookupId = documentoId + "_" + deptoId;

        DocumentoColaborativo nota = colaborativoRepo != null ? colaborativoRepo.findById(lookupId).orElse(null) : null;
        if (nota == null && colaborativoRepo != null) {
            Tramite tramite = (baseDoc.getTramiteId() != null && !baseDoc.getTramiteId().isBlank())
                    ? tramiteRepo.findById(baseDoc.getTramiteId()).orElse(null) : null;
            String politicaNombre = "Repositorio Corporativo";
            if (tramite != null && tramite.getPoliticaId() != null && politicaRepo != null) {
                politicaNombre = politicaRepo.findById(tramite.getPoliticaId())
                        .map(PoliticaNegocio::getNombre).orElse("Repositorio Corporativo");
            }
            String clienteNombre = (tramite != null && tramite.getClienteNombre() != null && !tramite.getClienteNombre().isBlank())
                    ? tramite.getClienteNombre() : "Documento General";
            nota = colaborativoRepo.save(DocumentoColaborativo.builder()
                    .id(lookupId)
                    .tenantId(baseDoc.getTenantId())
                    .politicaNombre(politicaNombre)
                    .clienteNombre(clienteNombre)
                    .departamentoId(deptoId)
                    .titulo("Notas: " + baseDoc.getNombreOriginal())
                    .contenido("# Notas de Trabajo Colaborativo - " + baseDoc.getNombreOriginal() + "\n\n" +
                            "**Archivo Original:** " + baseDoc.getNombreOriginal() + "\n" +
                            "**Política:** " + politicaNombre + "\n" +
                            "**Cliente:** " + clienteNombre + "\n\n" +
                            "Comienza a redactar notas, revisiones o reportes colaborativos aquí.")
                    .ultimoEditor((usuario.getNombre() + " " + (usuario.getApellido() != null ? usuario.getApellido() : "")).trim())
                    .actualizadoEn(Instant.now())
                    .build());
        } else if (nota != null && nota.getTenantId() == null) {
            nota.setTenantId(baseDoc.getTenantId());
            colaborativoRepo.save(nota);
        }

        HealthSnapshot health = checkHealth();
        if (!health.reachable()) {
            Map<String, Object> fallbackRes = new LinkedHashMap<>();
            fallbackRes.put("onlyofficeAvailable", false);
            fallbackRes.put("reachable", false);
            fallbackRes.put("fallbackToTiptap", true);
            fallbackRes.put("serverUrl", serverUrl != null ? serverUrl : "");
            fallbackRes.put("documentoId", nota != null ? nota.getOnlyOfficeDocId() : null);
            fallbackRes.put("reason", health.reason());
            return fallbackRes;
        }

        if (nota != null && nota.getOnlyOfficeDocId() != null && !nota.getOnlyOfficeDocId().isBlank()) {
            DocumentoVersionado existing = documentoRepo.findById(nota.getOnlyOfficeDocId()).orElse(null);
            if (existing != null && !"ELIMINADO".equalsIgnoreCase(existing.getEstado())) {
                return Map.of(
                        "onlyofficeAvailable", true,
                        "reachable", true,
                        "fallbackToTiptap", false,
                        "serverUrl", serverUrl != null ? serverUrl : "",
                        "documentoId", existing.getId(),
                        "titulo", nota.getTitulo(),
                        "migratedFromMarkdown", false
                );
            }
        }

        String notaTitulo = nota != null ? nota.getTitulo() : ("Notas_" + baseDoc.getNombreOriginal());
        String filename = ensureExtension("Nota_" + baseDoc.getNombreOriginal().replaceFirst("\\.[^.]+$", ""), ".docx");
        byte[] content = (converterService != null && nota != null)
                ? converterService.markdownToDocxBytes(notaTitulo, nota.getContenido())
                : createBlankWordBytes(notaTitulo);

        if (quotaService != null) {
            quotaService.validarSubidaStorage(baseDoc.getTenantId(), content.length);
        }

        String s3Key = s3KeyBuilder.buildGeneralKey(baseDoc.getTenantId(), "onlyoffice_notas", "v1_" + UUID.randomUUID().toString().substring(0, 6) + "_" + filename);
        String mime = FileMediaUtils.resolveContentType(filename, null);
        s3StorageService.uploadFile(s3Key, content, mime);
        String sha256 = FileMediaUtils.sha256Hex(content);
        String creatorName = (usuario.getNombre() + " " + (usuario.getApellido() != null ? usuario.getApellido() : "")).trim();

        DocumentoVersionado.Revision rev = DocumentoVersionado.Revision.builder()
                .version(1).s3Key(s3Key).s3Url(s3StorageService.generatePresignedUrl(s3Key))
                .accion(AccionDocumento.CREACION).usuarioId(usuario.getId()).usuarioNombre(creatorName)
                .rolUsuario(usuario.getRol()).timestamp(Instant.now()).sha256Hash(sha256).build();

        DocumentoVersionado noteDoc = documentoRepo.save(DocumentoVersionado.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(baseDoc.getTramiteId())
                .tenantId(baseDoc.getTenantId())
                .nombreOriginal(filename)
                .tipoMime(mime)
                .tamanoBytes((long) content.length)
                .clasificacion(baseDoc.getClasificacion() != null ? baseDoc.getClasificacion() : "GENERAL")
                .origen("ONLYOFFICE_NOTA")
                .creadoPorUsuarioId(usuario.getId())
                .departamentoOrigenId(deptoId)
                .permisos(permissionService.buildDefaultPermissions(usuario, baseDoc.getClasificacion()))
                .versionActual(1)
                .historial(new ArrayList<>(List.of(rev)))
                .creadoEn(Instant.now())
                .actualizadoEn(Instant.now())
                .estado("ACTIVO")
                .build());

        if (nota != null && colaborativoRepo != null) {
            nota.setOnlyOfficeDocId(noteDoc.getId());
            colaborativoRepo.save(nota);
        }

        return Map.of(
                "onlyofficeAvailable", true,
                "reachable", true,
                "fallbackToTiptap", false,
                "serverUrl", serverUrl != null ? serverUrl : "",
                "documentoId", noteDoc.getId(),
                "titulo", notaTitulo,
                "migratedFromMarkdown", true
        );
    }

    /**
     * Sincroniza HTML generado por AGENTE_IA hacia el .docx de ONLYOFFICE del trámite (best-effort).
     */
    public void syncHtmlToTramiteOfficeDraft(Tramite tramite, DocumentoBorrador borrador, String safeHtml, String actor) {
        if (tramite == null || borrador == null || converterService == null) return;
        byte[] docxBytes = converterService.htmlToDocxBytes(borrador.getNombre(), safeHtml);
        String mime = FileMediaUtils.resolveContentType("borrador.docx", null);
        String sha256 = FileMediaUtils.sha256Hex(docxBytes);

        if (borrador.getOnlyOfficeDocId() != null && !borrador.getOnlyOfficeDocId().isBlank()) {
            DocumentoVersionado doc = documentoRepo.findById(borrador.getOnlyOfficeDocId()).orElse(null);
            if (doc != null && !"ELIMINADO".equalsIgnoreCase(doc.getEstado())) {
                int nextV = doc.getVersionActual() + 1;
                String key = s3KeyBuilder.buildKey(tramite, "v" + nextV + "_" + doc.getNombreOriginal());
                s3StorageService.uploadFile(key, docxBytes, mime);
                if (doc.getHistorial() == null) doc.setHistorial(new ArrayList<>());
                doc.getHistorial().add(DocumentoVersionado.Revision.builder()
                        .version(nextV).s3Key(key).s3Url(s3StorageService.generatePresignedUrl(key))
                        .accion(AccionDocumento.MODIFICACION).usuarioId("agente-ia").usuarioNombre(actor)
                        .timestamp(Instant.now()).sha256Hash(sha256).build());
                doc.setVersionActual(nextV);
                doc.setActiveSessionKey(null);
                doc.setLastForcesaveS3Key(null);
                doc.setTamanoBytes((long) docxBytes.length);
                doc.setActualizadoEn(Instant.now());
                documentoRepo.save(doc);
                return;
            }
        }

        String filename = ensureExtension(borrador.getNombre().replaceAll("\\s+", "_"), ".docx");
        String key = s3KeyBuilder.buildKey(tramite, "v1_" + filename);
        s3StorageService.uploadFile(key, docxBytes, mime);
        DocumentoVersionado created = documentoRepo.save(DocumentoVersionado.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(tramite.getId())
                .tenantId(tramite.getTenantId())
                .nombreOriginal(filename)
                .tipoMime(mime)
                .tamanoBytes((long) docxBytes.length)
                .clasificacion("GENERAL")
                .origen("ONLYOFFICE_BORRADOR")
                .creadoPorUsuarioId("agente-ia")
                .permisos(new ArrayList<>())
                .versionActual(1)
                .historial(new ArrayList<>(List.of(DocumentoVersionado.Revision.builder()
                        .version(1).s3Key(key).s3Url(s3StorageService.generatePresignedUrl(key))
                        .accion(AccionDocumento.CREACION).usuarioId("agente-ia").usuarioNombre(actor)
                        .timestamp(Instant.now()).sha256Hash(sha256).build())))
                .creadoEn(Instant.now())
                .actualizadoEn(Instant.now())
                .estado("ACTIVO")
                .build());
        borrador.setOnlyOfficeDocId(created.getId());
        if (borradorRepo != null) {
            borradorRepo.save(borrador);
        }
    }

    /**
     * Sincroniza el contenido más reciente del .docx de ONLYOFFICE hacia DocumentoBorrador.contenidoHtml antes de compilar PDF.
     */
    public void syncOfficeDraftToBorradorHtml(String tramiteId) {
        syncOfficeDraftToBorradorHtml(tramiteId, null);
    }

    public void syncOfficeDraftToBorradorHtml(String tramiteId, Usuario usuario) {
        String expectedTenant = usuario != null ? usuario.getTenantId() : TenantContext.getCurrentTenant();
        if (expectedTenant != null && tramiteRepo != null) {
            Tramite tramite = tramiteRepo.findById(tramiteId).orElse(null);
            if (tramite != null && !Objects.equals(expectedTenant, tramite.getTenantId())) {
                throw new AccessDeniedException("Acceso denegado: El trámite pertenece a otro tenant.");
            }
        }
        if (borradorRepo == null || converterService == null) return;
        DocumentoBorrador borrador = borradorRepo.findByTramiteId(tramiteId).orElse(null);
        if (borrador == null || borrador.getOnlyOfficeDocId() == null || borrador.getOnlyOfficeDocId().isBlank()) return;
        DocumentoVersionado doc = documentoRepo.findById(borrador.getOnlyOfficeDocId()).orElse(null);
        if (doc == null || "ELIMINADO".equalsIgnoreCase(doc.getEstado())) return;
        if (expectedTenant != null && !Objects.equals(expectedTenant, doc.getTenantId())) {
            throw new AccessDeniedException("Acceso denegado: El documento pertenece a otro tenant.");
        }
        if (doc.getActualizadoEn() != null && borrador.getActualizadoEn() != null
                && !doc.getActualizadoEn().isAfter(borrador.getActualizadoEn())) {
            return;
        }
        try {
            byte[] bytes = downloadForOnlyOffice(doc.getId()).bytes();
            String html = converterService.docxBytesToSanitizedHtml(bytes);
            if (html != null && !html.isBlank()) {
                borrador.setContenidoHtml(html);
                borrador.setActualizadoEn(Instant.now());
                borradorRepo.save(borrador);
            }
        } catch (Exception e) {
            log.debug("No se pudo sincronizar .docx -> HTML antes de compilar PDF: {}", e.getMessage());
        }
    }

    private String ensureExtension(String filename, String ext) {
        String clean = filename.replaceAll("[\\\\/:*?\"<>|]", "_");
        return clean.toLowerCase().endsWith(ext) ? clean : clean + ext;
    }

    private String stripTrailingSlash(String url) {
        if (url == null) return "";
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private SecretKey getSigningKey() {
        byte[] raw = jwtSecret.getBytes(StandardCharsets.UTF_8);
        if (raw.length < 32) {
            try {
                raw = MessageDigest.getInstance("SHA-256").digest(raw);
            } catch (Exception e) {
                throw new RuntimeException("No se pudo derivar clave HMAC para ONLYOFFICE", e);
            }
        }
        return Keys.hmacShaKeyFor(raw);
    }

    public record DocumentPayload(String filename, String contentType, byte[] bytes) {}
}
