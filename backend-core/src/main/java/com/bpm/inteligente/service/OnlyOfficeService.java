package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.DocumentoVersionado;
import com.bpm.inteligente.domain.Tramite;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.domain.enums.AccionDocumento;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.exception.ResourceNotFoundException;
import com.bpm.inteligente.repository.DocumentoVersionadoRepository;
import com.bpm.inteligente.repository.TramiteRepository;
import com.bpm.inteligente.repository.UsuarioRepository;
import com.bpm.inteligente.util.FileMediaUtils;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import javax.crypto.SecretKey;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/**
 * Servicio de integración con ONLYOFFICE Document Server.
 * Genera configuraciones firmadas con JWT, crea plantillas Word/Excel/PowerPoint en blanco,
 * transmite binarios y procesa el callback de co-edición generando nuevas revisiones en MongoDB + S3.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OnlyOfficeService {

    private final DocumentoVersionadoRepository documentoRepo;
    private final TramiteRepository tramiteRepo;
    private final UsuarioRepository usuarioRepo;
    private final DocumentoPermissionService permissionService;
    private final S3StorageService s3StorageService;
    private final S3KeyBuilderService s3KeyBuilder;
    private final AuditService auditService;
    private final RestTemplate restTemplate = new RestTemplate();

    @Value("${onlyoffice.enabled:true}")
    private boolean onlyOfficeEnabled;

    @Value("${onlyoffice.server-url:http://localhost:8081}")
    private String serverUrl;

    @Value("${onlyoffice.internal-server-url:http://localhost:8081}")
    private String internalServerUrl;

    @Value("${onlyoffice.jwt-secret:onlyoffice_dev_secret_local}")
    private String jwtSecret;

    @Value("${onlyoffice.backend-internal-url:http://host.docker.internal:8080}")
    private String backendInternalUrl;

    public boolean isEnabled() {
        return onlyOfficeEnabled;
    }

    public String getServerUrl() {
        return serverUrl;
    }

    /**
     * Genera la configuración completa de ONLYOFFICE DocsAPI firmada con JWT HS256.
     */
    public Map<String, Object> buildEditorConfig(String documentoId, Usuario usuario) {
        DocumentoVersionado doc = documentoRepo.findById(documentoId)
                .orElseThrow(() -> new ResourceNotFoundException("DocumentoVersionado", "id", documentoId));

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

        String key = doc.getId() + "-v" + doc.getVersionActual();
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

        String token = Jwts.builder()
                .claims(config)
                .issuedAt(new Date())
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
            Jwts.parser().verifyWith(getSigningKey()).build().parseSignedClaims(token);
            return true;
        } catch (Exception e) {
            log.warn("Token JWT de ONLYOFFICE inválido: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Descarga los bytes actuales del documento para entregarlos a ONLYOFFICE Document Server.
     */
    public DocumentPayload downloadForOnlyOffice(String documentoId) {
        DocumentoVersionado doc = documentoRepo.findById(documentoId)
                .orElseThrow(() -> new ResourceNotFoundException("DocumentoVersionado", "id", documentoId));

        String mime = FileMediaUtils.resolveContentType(doc.getNombreOriginal(), doc.getTipoMime());
        DocumentoVersionado.Revision revision = resolveLatestRevision(doc);
        byte[] bytes = null;
        if (revision != null && revision.getS3Key() != null && s3StorageService.objectExists(revision.getS3Key())) {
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
     * Procesa el webhook callback de ONLYOFFICE (status=2 guardar al cerrar, status=6 forcesave).
     * Incrementa la versión del DocumentoVersionado, sube el nuevo binario y registra SHA-256 + AuditLog.
     */
    @Transactional
    public void processCallback(Map<String, Object> body, String docIdParam) {
        if (body == null || body.get("status") == null) {
            return;
        }
        int status = ((Number) body.get("status")).intValue();
        String key = body.get("key") != null ? body.get("key").toString() : "";
        log.info("ONLYOFFICE Callback recibido -> status={}, key={}, docIdParam={}", status, key, docIdParam);

        if (status != 2 && status != 6) {
            return;
        }

        String downloadUrl = body.get("url") != null ? body.get("url").toString() : null;
        if (downloadUrl == null || downloadUrl.isBlank()) {
            log.warn("ONLYOFFICE Callback status={} sin URL de descarga.", status);
            return;
        }

        String documentoId = (docIdParam != null && !docIdParam.isBlank())
                ? docIdParam
                : extractDocumentoIdFromKey(key);

        DocumentoVersionado doc = documentoRepo.findById(documentoId).orElse(null);
        if (doc == null) {
            log.error("DocumentoVersionado no encontrado para callback ONLYOFFICE id={}", documentoId);
            return;
        }

        byte[] newBytes = fetchCallbackBytes(downloadUrl);
        if (newBytes == null || newBytes.length == 0) {
            throw new RuntimeException("No se recibieron bytes válidos desde ONLYOFFICE callback url.");
        }

        int nuevaVersion = doc.getVersionActual() + 1;
        String versionedFilename = "v" + nuevaVersion + "_" + doc.getNombreOriginal();
        Tramite tramite = doc.getTramiteId() != null ? tramiteRepo.findById(doc.getTramiteId()).orElse(null) : null;
        String newS3Key = tramite != null
                ? s3KeyBuilder.buildKey(tramite, versionedFilename)
                : s3KeyBuilder.buildGeneralKey(doc.getTenantId(), "onlyoffice", versionedFilename);

        String mime = FileMediaUtils.resolveContentType(doc.getNombreOriginal(), doc.getTipoMime());
        s3StorageService.uploadFile(newS3Key, newBytes, mime);
        String sha256 = FileMediaUtils.sha256Hex(newBytes);

        Usuario editor = resolveCallbackUser(body);
        String editorId = editor != null ? editor.getId() : "onlyoffice-colaborativo";
        String editorNombre = editor != null
                ? (editor.getNombre() + " " + (editor.getApellido() != null ? editor.getApellido() : "")).trim()
                : "Editor Colaborativo ONLYOFFICE";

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
        doc.setTipoMime(mime);
        doc.setTamanoBytes((long) newBytes.length);
        doc.setActualizadoEn(Instant.now());
        documentoRepo.save(doc);

        auditService.registrar(doc.getTenantId(), editorId, editorNombre,
                status == 6 ? "ONLYOFFICE_FORCESAVE" : "ONLYOFFICE_GUARDADO",
                "DocumentoVersionado", doc.getId(),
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

    private String extractDocumentoIdFromKey(String key) {
        int idx = key.lastIndexOf("-v");
        return idx > 0 ? key.substring(0, idx) : key;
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
