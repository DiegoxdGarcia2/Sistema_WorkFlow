package com.bpm.inteligente.controller;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.HandlerMapping;

import com.bpm.inteligente.service.DocumentoPermissionService;
import com.bpm.inteligente.service.DocumentoService;
import com.bpm.inteligente.config.TenantContext;
import com.bpm.inteligente.service.OnlyOfficeService;
import com.bpm.inteligente.service.S3StorageService;
import com.bpm.inteligente.service.S3KeyBuilderService;
import com.bpm.inteligente.service.SignedDownloadTokenService;
import com.bpm.inteligente.domain.DocumentoVersionado;
import com.bpm.inteligente.domain.RegistroActividad;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.repository.DocumentoVersionadoRepository;
import com.bpm.inteligente.repository.RegistroActividadRepository;
import com.bpm.inteligente.util.FileMediaUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;

import com.bpm.inteligente.domain.Tramite;
import com.bpm.inteligente.repository.TramiteRepository;
import com.bpm.inteligente.exception.ResourceNotFoundException;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.util.UriUtils;

@Slf4j
@RestController
@RequestMapping("/api/archivos")
public class ArchivoController {

    private static final long MAX_FILE_BYTES = 100L * 1024 * 1024;

    private final S3StorageService s3StorageService;
    private final S3KeyBuilderService s3KeyBuilder;
    private final DocumentoVersionadoRepository documentoRepository;
    private final TramiteRepository tramiteRepository;
    private final RegistroActividadRepository registroRepository;
    private final DocumentoService documentoService;
    private final DocumentoPermissionService permissionService;
    private final com.bpm.inteligente.service.SubscriptionQuotaService quotaService;
    private final OnlyOfficeService onlyOfficeService;

    @Autowired(required = false)
    private SignedDownloadTokenService downloadTokenService;

    public ArchivoController(
            S3StorageService s3StorageService,
            S3KeyBuilderService s3KeyBuilder,
            DocumentoVersionadoRepository documentoRepository,
            TramiteRepository tramiteRepository,
            RegistroActividadRepository registroRepository,
            DocumentoService documentoService,
            DocumentoPermissionService permissionService,
            com.bpm.inteligente.service.SubscriptionQuotaService quotaService,
            OnlyOfficeService onlyOfficeService) {
        this.s3StorageService = s3StorageService;
        this.s3KeyBuilder = s3KeyBuilder;
        this.documentoRepository = documentoRepository;
        this.tramiteRepository = tramiteRepository;
        this.registroRepository = registroRepository;
        this.documentoService = documentoService;
        this.permissionService = permissionService;
        this.quotaService = quotaService;
        this.onlyOfficeService = onlyOfficeService;
    }

    @PostMapping("/upload")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<?> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "tramiteId", required = false) String tramiteId,
            @AuthenticationPrincipal Usuario usuario) {
        String originalName = file.getOriginalFilename();
        System.out.println("📤 Iniciando subida: " + originalName + " (tramiteId: " + tramiteId + ")");
        try {
            String ext = FileMediaUtils.getExtension(originalName);
            String dotExt = ext.isEmpty() ? "" : "." + ext;

            if (file.getSize() > MAX_FILE_BYTES) {
                return ResponseEntity.badRequest().body("El archivo supera el límite de tamaño permitido de 100MB.");
            }
            if (!FileMediaUtils.isAllowedUploadExtension(originalName)) {
                return ResponseEntity.badRequest().body(
                        "Formato de archivo no permitido. Se aceptan PDF, Office (Word, Excel, PowerPoint), imágenes y videos.");
            }
            if (usuario != null && usuario.getTenantId() != null) {
                quotaService.validarSubidaStorage(usuario.getTenantId(), file.getSize());
            }

            String key = null;
            if (tramiteId != null && !tramiteId.trim().isEmpty()) {
                Optional<Tramite> tramiteOpt = tramiteRepository.findById(tramiteId);
                if (tramiteOpt.isPresent()) {
                    Tramite tramite = tramiteOpt.get();
                    if (usuario != null) {
                        if (!Objects.equals(tramite.getTenantId(), usuario.getTenantId())) {
                            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("El trámite pertenece a otro tenant.");
                        }
                        if (usuario.getRol() == com.bpm.inteligente.domain.enums.RolUsuario.CLIENTE
                                && !Objects.equals(tramite.getClienteId(), usuario.getClienteId())) {
                            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("No autorizado para subir archivos a este trámite.");
                        }
                    }
                    key = s3KeyBuilder.buildKey(tramite, "v1_" + originalName);
                }
            }
            if (key == null) {
                String resolvedTenantId = (usuario != null && usuario.getTenantId() != null)
                        ? usuario.getTenantId()
                        : TenantContext.getCurrentTenant();
                String safeOrig = (originalName != null && !originalName.isBlank()) ? originalName
                        : ("archivo" + dotExt);
                String folder = (tramiteId != null && !tramiteId.trim().isEmpty()) ? ("tramite_" + tramiteId)
                        : "prerrequisitos_temporales";
                key = s3KeyBuilder.buildGeneralKey(resolvedTenantId, folder,
                        UUID.randomUUID().toString().substring(0, 8) + "_" + safeOrig);
            }

            String resolvedMime = FileMediaUtils.resolveContentType(originalName, file.getContentType());
            s3StorageService.uploadFile(key, file.getBytes(), resolvedMime);

            DocumentoVersionado linkedDoc = null;
            if (tramiteId != null && !tramiteId.trim().isEmpty()) {
                linkedDoc = documentoService.registrarArchivoEnRepositorio(
                        tramiteId, originalName, key, resolvedMime, file.getSize(), usuario);
            }

            String localDownloadUrl = linkedDoc != null
                    ? "/api/archivos/download/" + linkedDoc.getId()
                    : "/api/archivos/download/" + key;

            System.out.println("✅ Subida exitosa. Key: " + key);

            return ResponseEntity.ok(ArchivoResponse.builder()
                    .id(linkedDoc != null ? linkedDoc.getId() : key)
                    .documentoId(linkedDoc != null ? linkedDoc.getId() : null)
                    .s3Key(key)
                    .nombre(originalName)
                    .tipo(resolvedMime)
                    .tamano(file.getSize())
                    .subidoEn(Instant.now())
                    .url(localDownloadUrl)
                    .build());
        } catch (Exception e) {
            System.err.println("❌ ERROR en subida S3: " + e.getMessage());
            e.printStackTrace();
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(java.util.Map.of("error", "Error al subir archivo: " + e.getMessage()));
        }
    }

    @PostMapping("/upload-cliente")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<?> uploadCliente(
            @RequestParam("file") MultipartFile file,
            @RequestParam("tramiteId") String tramiteId,
            @AuthenticationPrincipal Usuario usuario) {
        log.info("Iniciando subida de cliente para tramiteId: {}, archivo: {}", tramiteId, file.getOriginalFilename());
        String originalName = file.getOriginalFilename();
        try {
            if (file.getSize() > MAX_FILE_BYTES) {
                return ResponseEntity.badRequest().body("El archivo supera el límite de tamaño permitido de 100MB.");
            }
            if (!FileMediaUtils.isAllowedUploadExtension(originalName)) {
                return ResponseEntity.badRequest().body("Formato de archivo no permitido.");
            }

            Tramite tramite = tramiteRepository.findById(tramiteId)
                    .orElseThrow(() -> new ResourceNotFoundException("Tramite", "id", tramiteId));
            if (usuario != null) {
                if (!java.util.Objects.equals(tramite.getTenantId(), usuario.getTenantId())) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN).body("El trámite pertenece a otro tenant.");
                }
                if (usuario.getRol() == com.bpm.inteligente.domain.enums.RolUsuario.CLIENTE
                        && !java.util.Objects.equals(tramite.getClienteId(), usuario.getClienteId())) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN).body("No autorizado para subir archivos a este trámite.");
                }
            }
            quotaService.validarSubidaStorage(tramite.getTenantId(), file.getSize());
            String key = s3KeyBuilder.buildKey(tramite, "v1_" + originalName);
            String resolvedMime = FileMediaUtils.resolveContentType(originalName, file.getContentType());

            s3StorageService.uploadFile(key, file.getBytes(), resolvedMime);
            DocumentoVersionado linkedDoc = documentoService.registrarArchivoEnRepositorio(
                    tramiteId, originalName, key, resolvedMime, file.getSize(), usuario);

            String localDownloadUrl = linkedDoc != null
                    ? "/api/archivos/download/" + linkedDoc.getId()
                    : "/api/archivos/download/" + key;

            System.out.println("✅ Subida cliente exitosa. Key: " + key);

            return ResponseEntity.ok(ArchivoResponse.builder()
                    .id(linkedDoc != null ? linkedDoc.getId() : key)
                    .documentoId(linkedDoc != null ? linkedDoc.getId() : null)
                    .s3Key(key)
                    .nombre(originalName)
                    .tipo(resolvedMime)
                    .tamano(file.getSize())
                    .subidoEn(Instant.now())
                    .url(localDownloadUrl)
                    .build());
        } catch (ResourceNotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
        } catch (Exception e) {
            System.err.println("❌ ERROR en subida cliente: " + e.getMessage());
            e.printStackTrace();
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(java.util.Map.of("error", "Error al subir archivo cliente: " + e.getMessage()));
        }
    }

    @GetMapping("/download-ticket")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> createDownloadTicket(
            @RequestParam("target") String target,
            @RequestParam(value = "mode", defaultValue = "download") String mode,
            @AuthenticationPrincipal Usuario usuario) {
        if (target == null || target.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Parámetro target obligatorio."));
        }
        String cleanTarget = target.trim();
        Optional<DocumentoVersionado> docOpt = documentoRepository.findById(cleanTarget);
        String tenantId = usuario != null ? usuario.getTenantId() : TenantContext.getCurrentTenant();
        if (docOpt.isPresent()) {
            DocumentoVersionado doc = docOpt.get();
            if (usuario != null && !permissionService.hasPermission(doc, usuario, "READ")) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Acceso denegado a este documento."));
            }
            tenantId = doc.getTenantId();
        } else {
            if (tenantId == null || tenantId.isBlank() || !s3KeyBuilder.isKeyOwnedByTenant(cleanTarget, tenantId)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of("message", "Acceso denegado: la clave S3 no pertenece a su tenant."));
            }
        }
        String token = downloadTokenService.createToken(cleanTarget, tenantId);
        String prefix = "preview".equalsIgnoreCase(mode) ? "/api/archivos/preview/" : "/api/archivos/download/";
        String encodedTarget = encodePathSegments(cleanTarget);
        return ResponseEntity.ok(Map.of(
                "url", prefix + encodedTarget + "?dl_token=" + token,
                "dlToken", token,
                "expiresInSeconds", 300
        ));
    }

    /**
     * Endpoint de previsualización inline para PDF, imágenes y video (requiere JWT o dl_token firmado).
     */
    @GetMapping("/preview/**")
    public ResponseEntity<?> preview(
            HttpServletRequest request,
            @RequestParam(value = "dl_token", required = false) String dlToken,
            @AuthenticationPrincipal Usuario usuario) {
        try {
            String rawKey = extractWildcardKey(request, "/preview/");
            boolean validTicket = downloadTokenService != null && downloadTokenService.isValidForTarget(dlToken, rawKey);
            if (usuario == null && !validTicket) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Se requiere autenticación o ticket válido.");
            }

            String key = rawKey;
            Optional<DocumentoVersionado> docOpt = documentoRepository.findById(key);
            String resolvedFilename = key;
            String fallbackMime = null;

            if (docOpt.isPresent()) {
                DocumentoVersionado doc = docOpt.get();
                if (usuario != null && !permissionService.hasPermission(doc, usuario, "READ")) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Acceso denegado a este documento.");
                }
                if (usuario == null && validTicket) {
                    String tokenTenant = downloadTokenService.extractTenantId(dlToken);
                    if (tokenTenant == null || tokenTenant.isBlank() || !tokenTenant.equals(doc.getTenantId())) {
                        return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Ticket inválido para este tenant.");
                    }
                }
                resolvedFilename = doc.getNombreOriginal();
                fallbackMime = doc.getTipoMime();
                DocumentoVersionado.Revision revision = resolveCurrentRevision(doc);
                if (revision != null && revision.getS3Key() != null) {
                    key = revision.getS3Key();
                }
            } else {
                String callerTenant = usuario != null ? usuario.getTenantId()
                        : (validTicket ? downloadTokenService.extractTenantId(dlToken) : null);
                if (callerTenant == null || callerTenant.isBlank() || !s3KeyBuilder.isKeyOwnedByTenant(rawKey, callerTenant)) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Acceso denegado: clave fuera del tenant autorizado.");
                }
            }

            byte[] fileBytes = s3StorageService.downloadFile(key);
            String contentType = FileMediaUtils.resolveContentType(resolvedFilename, fallbackMime);
            String ext = FileMediaUtils.getExtension(resolvedFilename);
            boolean forceSandboxAttachment = "svg".equals(ext) || "html".equals(ext) || "htm".equals(ext);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.parseMediaType(contentType));
            headers.set("X-Content-Type-Options", "nosniff");
            if (forceSandboxAttachment) {
                headers.set("Content-Security-Policy", "sandbox");
                headers.setContentDisposition(ContentDisposition.attachment()
                        .filename(resolvedFilename.contains("/")
                                ? resolvedFilename.substring(resolvedFilename.lastIndexOf('/') + 1)
                                : resolvedFilename, StandardCharsets.UTF_8)
                        .build());
            } else {
                headers.setContentDisposition(ContentDisposition.inline()
                        .filename(resolvedFilename.contains("/")
                                ? resolvedFilename.substring(resolvedFilename.lastIndexOf('/') + 1)
                                : resolvedFilename, StandardCharsets.UTF_8)
                        .build());
            }
            return new ResponseEntity<>(fileBytes, headers, HttpStatus.OK);
        } catch (Exception e) {
            log.warn("Error en preview archivo: {}", e.getMessage());
            return ResponseEntity.notFound().build();
        }
    }

    @GetMapping("/download/**")
    public ResponseEntity<?> download(
            HttpServletRequest request,
            @RequestParam(value = "dl_token", required = false) String dlToken,
            @AuthenticationPrincipal Usuario usuario) {
        try {
            String rawKey = extractWildcardKey(request, "/download/");
            boolean validTicket = downloadTokenService != null && downloadTokenService.isValidForTarget(dlToken, rawKey);
            if (usuario == null && !validTicket) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Se requiere autenticación o ticket válido.");
            }

            String key = rawKey;
            String resolvedFilename = key;
            String fallbackMime = null;

            Optional<DocumentoVersionado> docOpt = documentoRepository.findById(key);
            if (docOpt.isPresent()) {
                DocumentoVersionado doc = docOpt.get();
                if (usuario != null && !permissionService.hasPermission(doc, usuario, "READ")) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Acceso denegado a este documento.");
                }
                if (usuario == null && validTicket) {
                    String tokenTenant = downloadTokenService.extractTenantId(dlToken);
                    if (tokenTenant == null || tokenTenant.isBlank() || !tokenTenant.equals(doc.getTenantId())) {
                        return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Ticket inválido para este tenant.");
                    }
                }
                resolvedFilename = doc.getNombreOriginal();
                fallbackMime = doc.getTipoMime();
                DocumentoVersionado.Revision revision = resolveCurrentRevision(doc);
                if (revision != null && revision.getS3Key() != null) {
                    key = revision.getS3Key();
                }
            } else {
                String callerTenant = usuario != null ? usuario.getTenantId()
                        : (validTicket ? downloadTokenService.extractTenantId(dlToken) : null);
                if (callerTenant == null || callerTenant.isBlank() || !s3KeyBuilder.isKeyOwnedByTenant(rawKey, callerTenant)) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Acceso denegado: clave fuera del tenant autorizado.");
                }
            }

            if (s3StorageService.isMockMode() || s3StorageService.existsInFallback(key)) {
                byte[] fileBytes = s3StorageService.downloadFile(key);
                String contentType = FileMediaUtils.resolveContentType(resolvedFilename, fallbackMime);
                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.parseMediaType(contentType));
                headers.set("X-Content-Type-Options", "nosniff");
                String ext = FileMediaUtils.getExtension(resolvedFilename);
                if ("svg".equals(ext) || "html".equals(ext) || "htm".equals(ext)) {
                    headers.set("Content-Security-Policy", "sandbox");
                    headers.setContentDisposition(ContentDisposition.attachment().filename(resolvedFilename, StandardCharsets.UTF_8).build());
                }
                return new ResponseEntity<>(fileBytes, headers, HttpStatus.OK);
            }

            String presignedUrl = s3StorageService.generatePresignedUrl(key);
            return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(presignedUrl)).build();
        } catch (Exception e) {
            log.warn("Error en download S3: {}", e.getMessage());
            return ResponseEntity.notFound().build();
        }
    }

    private String encodePathSegments(String path) {
        if (path == null || path.isEmpty()) {
            return "";
        }
        String[] parts = path.split("/", -1);
        for (int i = 0; i < parts.length; i++) {
            parts[i] = UriUtils.encodePathSegment(parts[i], StandardCharsets.UTF_8);
        }
        return String.join("/", parts);
    }

    private String extractWildcardKey(HttpServletRequest request, String marker) {
        String fullPath = (String) request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);
        String key = fullPath.substring(fullPath.indexOf(marker) + marker.length());
        try {
            key = java.net.URLDecoder.decode(key, StandardCharsets.UTF_8);
        } catch (Exception e) {
            System.err.println("⚠️ Error al decodificar la clave: " + e.getMessage());
        }
        return key;
    }

    private DocumentoVersionado.Revision resolveCurrentRevision(DocumentoVersionado doc) {
        if (doc.getHistorial() == null || doc.getHistorial().isEmpty()) {
            return null;
        }
        int currentVersion = doc.getVersionActual();
        return doc.getHistorial().stream()
                .filter(r -> r.getVersion() == currentVersion)
                .findFirst()
                .orElse(doc.getHistorial().get(doc.getHistorial().size() - 1));
    }

    @GetMapping("/test-s3")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<?> testS3() {
        try {
            boolean mock = s3StorageService.isMockMode();
            String testKey = "_test/ping-" + System.currentTimeMillis() + ".txt";
            byte[] payload = ("smartflow-s3-ok-" + Instant.now()).getBytes(StandardCharsets.UTF_8);
            boolean s3Writable = false;
            boolean existsInStorage = false;
            int downloadedBytes = 0;
            List<String> sampleObjects = List.of();
            if (!mock) {
                s3Writable = s3StorageService.isS3Writable();
                s3StorageService.uploadFile(testKey, payload, "text/plain");
                existsInStorage = s3StorageService.objectExists(testKey);
                byte[] roundTrip = s3StorageService.downloadFile(testKey);
                downloadedBytes = roundTrip != null ? roundTrip.length : 0;
                if (s3Writable) {
                    sampleObjects = s3StorageService.listObjects("tenants/", 15);
                }
                s3StorageService.deleteFile(testKey);
            }
            String storageMode = mock ? "MOCK_MODE" : (s3Writable ? "AWS_S3" : "GRIDFS_FALLBACK");
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("s3_status", mock ? "MOCK_MODE" : (s3Writable ? "CONNECTED" : "FALLBACK_GRIDFS"));
            result.put("storage_mode", storageMode);
            result.put("mock", mock);
            result.put("bucket", s3StorageService.getBucketName());
            result.put("region", s3StorageService.getRegion());
            result.put("test_upload", mock ? "skipped" : (existsInStorage ? "success" : "failed"));
            result.put("existsInStorage", existsInStorage);
            result.put("downloadedBytes", downloadedBytes);
            result.put("tenantsObjectsSampleCount", sampleObjects.size());
            result.put("tenantsObjectsSample", sampleObjects);
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(Map.of(
                    "s3_status", "ERROR",
                    "bucket", s3StorageService.getBucketName(),
                    "error", e.getMessage()));
        }
    }

    /**
     * Audita documentos del tenant en MongoDB vs el bucket real AWS S3:
     * 1) Limpia duplicados corruptos cuya s3Key era el ID de otro
     * DocumentoVersionado.
     * 2) Sube a S3 cualquier archivo cuyo binario estuviera en disco local
     * (uploads/) o en datos semilla.
     * 3) Verifica existencia real con HeadObject / GetObject y actualiza presigned
     * URLs.
     */
    @PostMapping("/sync-s3")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<?> syncDocumentsWithS3(@AuthenticationPrincipal Usuario usuario) {
        if (s3StorageService.isMockMode()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                    "error",
                    "S3 está en modo MOCK (credenciales AWS vacías). Configura AWS_ACCESS_KEY_ID y AWS_SECRET_ACCESS_KEY."));
        }

        String tenantId = usuario != null ? usuario.getTenantId() : TenantContext.getCurrentTenant();
        if (tenantId == null || tenantId.isBlank()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "error", "Tenant requerido para sincronizar documentos S3."));
        }
        String tenantPrefix = s3KeyBuilder.resolveTenantPrefix(tenantId);
        if (tenantPrefix == null || tenantPrefix.isBlank() || "tenants//".equals(tenantPrefix)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "error", "Prefijo de tenant inválido para sincronización S3."));
        }
        List<DocumentoVersionado> docs = documentoRepository.findByTenantIdAndEstado(tenantId, "ACTIVO");

        int duplicatesRemoved = 0;
        int alreadyInS3 = 0;
        int syncedFromLocal = 0;
        int materializedSeeds = 0;
        int reorganizedKeys = 0;
        int orphanObjectsDeleted = 0;
        List<String> syncedKeys = new ArrayList<>();
        List<String> reorganizedList = new ArrayList<>();
        List<String> deletedBucketKeys = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        Set<String> activeValidKeys = new HashSet<>();

        for (DocumentoVersionado doc : docs) {
            if (!"ACTIVO".equalsIgnoreCase(doc.getEstado())) {
                if (doc.getHistorial() != null) {
                    doc.getHistorial().stream()
                            .map(DocumentoVersionado.Revision::getS3Key)
                            .filter(k -> k != null && s3KeyBuilder.isCanonicalHumanKey(k))
                            .forEach(activeValidKeys::add);
                }
                continue;
            }
            DocumentoVersionado.Revision rev = resolveCurrentRevision(doc);
            if (rev == null || rev.getS3Key() == null || rev.getS3Key().isBlank()) {
                continue;
            }
            String s3Key = rev.getS3Key();

            // 1. Detectar duplicado corrupto donde s3Key era el ID de otro
            // DocumentoVersionado
            if (!s3Key.contains("/") && documentoRepository.existsById(s3Key) && !s3Key.equals(doc.getId())) {
                documentoRepository.delete(doc);
                duplicatesRemoved++;
                continue;
            }

            try {
                boolean existsInBucket = s3StorageService.objectExists(s3Key);
                String resolvedMime = FileMediaUtils.resolveContentType(doc.getNombreOriginal(), doc.getTipoMime());
                byte[] currentBytes = null;

                if (!existsInBucket) {
                    boolean fromLocalDisk = false;
                    Path localPath = s3StorageService.resolveSafeLocalPath(Paths.get("uploads"), s3Key);
                    if (Files.exists(localPath)) {
                        currentBytes = Files.readAllBytes(localPath);
                        fromLocalDisk = true;
                    } else {
                        currentBytes = buildMaterializedContentForMissingSeed(doc.getNombreOriginal(), doc.getId());
                    }
                    if (currentBytes != null && currentBytes.length > 0) {
                        if (fromLocalDisk) {
                            syncedFromLocal++;
                        } else {
                            materializedSeeds++;
                        }
                    }
                } else {
                    alreadyInS3++;
                }

                // 2. Reorganizar si la key no cumple la estructura legible
                // (tenants/{Tenant}/...)
                String targetKey = s3Key;
                if (!s3KeyBuilder.isCanonicalHumanKey(s3Key)) {
                    Tramite tramite = (doc.getTramiteId() != null && !doc.getTramiteId().isBlank())
                            ? tramiteRepository.findById(doc.getTramiteId()).orElse(null)
                            : null;
                    String safeName = (doc.getNombreOriginal() != null && !doc.getNombreOriginal().isBlank())
                            ? doc.getNombreOriginal()
                            : ("doc_" + doc.getId().substring(0, 6));
                    String versionedName = "v" + Math.max(1, rev.getVersion()) + "_" + safeName;
                    targetKey = (tramite != null)
                            ? s3KeyBuilder.buildKey(tramite, versionedName)
                            : s3KeyBuilder.buildGeneralKey(doc.getTenantId(), "historico_tramites",
                                    doc.getId().substring(0, Math.min(6, doc.getId().length())) + "_" + versionedName);

                    if (currentBytes == null && existsInBucket) {
                        currentBytes = s3StorageService.downloadFile(s3Key);
                    }
                }

                boolean needsUploadOrUpdate = (!existsInBucket && currentBytes != null && currentBytes.length > 0)
                        || !targetKey.equals(s3Key)
                        || (rev.getS3Url() != null && rev.getS3Url().contains("mock-signature=true"));

                if (needsUploadOrUpdate) {
                    if ((!existsInBucket || !targetKey.equals(s3Key)) && currentBytes != null
                            && currentBytes.length > 0) {
                        s3StorageService.uploadFile(targetKey, currentBytes, resolvedMime);
                        syncedKeys.add(targetKey);
                    }
                    if (!targetKey.equals(s3Key)) {
                        reorganizedKeys++;
                        reorganizedList.add(s3Key + " -> " + targetKey);
                        rev.setS3Key(targetKey);
                    }
                    rev.setS3Url(s3StorageService.generatePresignedUrl(targetKey));
                    if (currentBytes != null && currentBytes.length > 0) {
                        rev.setSha256Hash(FileMediaUtils.sha256Hex(currentBytes));
                        doc.setTamanoBytes((long) currentBytes.length);
                    }
                    doc.setTipoMime(resolvedMime);
                    doc.setActualizadoEn(Instant.now());
                    documentoRepository.save(doc);
                }

                activeValidKeys.add(targetKey);
                if (doc.getHistorial() != null) {
                    for (DocumentoVersionado.Revision histRev : doc.getHistorial()) {
                        if (histRev.getS3Key() != null && s3KeyBuilder.isCanonicalHumanKey(histRev.getS3Key())) {
                            activeValidKeys.add(histRev.getS3Key());
                        }
                    }
                }
            } catch (Exception e) {
                errors.add(doc.getId() + " (" + s3Key + "): " + e.getMessage());
            }
        }

        // 3. Migrar referencias heredadas en RegistroActividad si apuntan a archivos
        // sueltos aún existentes en S3 (estrictamente dentro del tenant)
        List<RegistroActividad> registros = registroRepository.findByTenantId(tenantId);
        for (RegistroActividad reg : registros) {
            if (reg.getArchivos() == null || reg.getArchivos().isEmpty()) {
                continue;
            }
            boolean regModified = false;
            Tramite tramite = reg.getTramiteId() != null ? tramiteRepository.findById(reg.getTramiteId()).orElse(null)
                    : null;
            if (tramite != null && !Objects.equals(tenantId, tramite.getTenantId())) {
                continue;
            }
            for (RegistroActividad.ArchivoInfo arch : reg.getArchivos()) {
                String oldRef = arch.getId();
                if (oldRef == null || oldRef.isBlank() || oldRef.startsWith("offline://")) {
                    continue;
                }
                if (documentoRepository.existsById(oldRef) || s3KeyBuilder.isCanonicalHumanKey(oldRef)) {
                    if (s3KeyBuilder.isCanonicalHumanKey(oldRef)) {
                        activeValidKeys.add(oldRef);
                    }
                    continue;
                }
                if (tramite != null && s3StorageService.objectExists(oldRef)) {
                    try {
                        byte[] bytes = s3StorageService.downloadFile(oldRef);
                        String resolvedMime = FileMediaUtils.resolveContentType(arch.getNombre(), arch.getTipo());
                        String canonicalKey = s3KeyBuilder.buildKey(tramite,
                                "v1_" + (arch.getNombre() != null ? arch.getNombre() : "archivo"));
                        s3StorageService.uploadFile(canonicalKey, bytes, resolvedMime);
                        arch.setId(canonicalKey);
                        arch.setPath("/api/archivos/download/" + canonicalKey);
                        activeValidKeys.add(canonicalKey);
                        reorganizedKeys++;
                        reorganizedList.add(oldRef + " -> " + canonicalKey);
                        regModified = true;
                    } catch (Exception e) {
                        errors.add("Registro " + reg.getId() + " (" + oldRef + "): " + e.getMessage());
                    }
                }
            }
            if (regModified) {
                registroRepository.save(reg);
            }
        }

        // 4. Limpiar objetos sueltos/huérfanos únicamente dentro del prefijo del tenant actual
        List<String> allBucketKeys = s3StorageService.listAllObjects(tenantPrefix);
        for (String bucketKey : allBucketKeys) {
            if (!bucketKey.startsWith(tenantPrefix) || activeValidKeys.contains(bucketKey)) {
                continue;
            }
            boolean isDirtyOrLegacyKey = !s3KeyBuilder.isCanonicalHumanKey(bucketKey)
                    || bucketKey.contains("/client-cre-")
                    || bucketKey.contains("/prerrequisitos_temporales/");
            if (isDirtyOrLegacyKey) {
                try {
                    s3StorageService.deleteFile(bucketKey);
                    orphanObjectsDeleted++;
                    deletedBucketKeys.add(bucketKey);
                } catch (Exception e) {
                    errors.add("No se pudo eliminar huérfano S3 (" + bucketKey + "): " + e.getMessage());
                }
            }
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("bucket", s3StorageService.getBucketName());
        summary.put("region", s3StorageService.getRegion());
        summary.put("totalScanned", docs.size());
        summary.put("alreadyInS3", alreadyInS3);
        summary.put("duplicatesRemoved", duplicatesRemoved);
        summary.put("syncedFromLocal", syncedFromLocal);
        summary.put("materializedSeeds", materializedSeeds);
        summary.put("reorganizedKeys", reorganizedKeys);
        summary.put("reorganizedList", reorganizedList);
        summary.put("orphanObjectsDeleted", orphanObjectsDeleted);
        summary.put("deletedBucketKeys", deletedBucketKeys);
        summary.put("remainingBucketCount", Math.max(0, allBucketKeys.size() - orphanObjectsDeleted));
        summary.put("syncedKeys", syncedKeys);
        summary.put("errors", errors);
        return ResponseEntity.ok(summary);
    }

    private byte[] buildMaterializedContentForMissingSeed(String nombreOriginal, String docId) {
        String ext = FileMediaUtils.getExtension(nombreOriginal);
        if ("docx".equals(ext) || "doc".equals(ext)) {
            return onlyOfficeService.createBlankWordBytes(nombreOriginal);
        }
        if ("xlsx".equals(ext) || "xls".equals(ext)) {
            return onlyOfficeService.createBlankExcelBytes(nombreOriginal);
        }
        if ("pptx".equals(ext) || "ppt".equals(ext)) {
            return onlyOfficeService.createBlankPowerPointBytes(nombreOriginal);
        }
        if ("pdf".equals(ext)) {
            return buildMinimalPdfBytes(nombreOriginal, docId);
        }
        String text = "SmartFlow Document Backup\nDocumento: " + nombreOriginal + "\nID: " + docId + "\nSincronizado: "
                + Instant.now();
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private byte[] buildMinimalPdfBytes(String title, String docId) {
        String safeTitle = (title != null ? title : "Documento").replaceAll("[^a-zA-Z0-9 ._-]", "");
        String safeId = (docId != null ? docId : "").replaceAll("[^a-zA-Z0-9_-]", "");
        String streamContent = "BT /F1 14 Tf 50 750 Td (SmartFlow BPM - Archivo Verificado en AWS S3) Tj "
                + "0 -26 Td (" + safeTitle + ") Tj "
                + "0 -20 Td (ID: " + safeId + ") Tj ET";
        byte[] streamBytes = streamContent.getBytes(StandardCharsets.US_ASCII);

        StringBuilder pdf = new StringBuilder();
        pdf.append("%PDF-1.4\n");
        int off1 = pdf.length();
        pdf.append("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
        int off2 = pdf.length();
        pdf.append("2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n");
        int off3 = pdf.length();
        pdf.append(
                "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>\nendobj\n");
        int off4 = pdf.length();
        pdf.append("4 0 obj\n<< /Length ").append(streamBytes.length).append(" >>\nstream\n")
                .append(streamContent).append("\nendstream\nendobj\n");
        int off5 = pdf.length();
        pdf.append("5 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n");
        int xrefOffset = pdf.length();
        pdf.append("xref\n0 6\n");
        pdf.append("0000000000 65535 f \n");
        pdf.append(String.format("%010d 00000 n \n", off1));
        pdf.append(String.format("%010d 00000 n \n", off2));
        pdf.append(String.format("%010d 00000 n \n", off3));
        pdf.append(String.format("%010d 00000 n \n", off4));
        pdf.append(String.format("%010d 00000 n \n", off5));
        pdf.append("trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n").append(xrefOffset).append("\n%%EOF");
        return pdf.toString().getBytes(StandardCharsets.US_ASCII);
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ArchivoResponse {
        private String id;
        private String documentoId;
        private String s3Key;
        private String nombre;
        private String tipo;
        private long tamano;
        private Instant subidoEn;
        private String url;
    }
}
