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
import com.bpm.inteligente.service.S3StorageService;
import com.bpm.inteligente.service.S3KeyBuilderService;
import com.bpm.inteligente.domain.DocumentoVersionado;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.repository.DocumentoVersionadoRepository;
import com.bpm.inteligente.util.FileMediaUtils;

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
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/api/archivos")
public class ArchivoController {

    private static final long MAX_FILE_BYTES = 100L * 1024 * 1024;

    private final S3StorageService s3StorageService;
    private final S3KeyBuilderService s3KeyBuilder;
    private final DocumentoVersionadoRepository documentoRepository;
    private final TramiteRepository tramiteRepository;
    private final DocumentoService documentoService;
    private final DocumentoPermissionService permissionService;

    public ArchivoController(
            S3StorageService s3StorageService,
            S3KeyBuilderService s3KeyBuilder,
            DocumentoVersionadoRepository documentoRepository,
            TramiteRepository tramiteRepository,
            DocumentoService documentoService,
            DocumentoPermissionService permissionService) {
        this.s3StorageService = s3StorageService;
        this.s3KeyBuilder = s3KeyBuilder;
        this.documentoRepository = documentoRepository;
        this.tramiteRepository = tramiteRepository;
        this.documentoService = documentoService;
        this.permissionService = permissionService;
    }

    @PostMapping("/upload")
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
                return ResponseEntity.badRequest().body("Formato de archivo no permitido. Se aceptan PDF, Office (Word, Excel, PowerPoint), imágenes y videos.");
            }

            String key;
            if (tramiteId != null && !tramiteId.trim().isEmpty()) {
                Optional<Tramite> tramiteOpt = tramiteRepository.findById(tramiteId);
                if (tramiteOpt.isPresent()) {
                    key = s3KeyBuilder.buildKey(tramiteOpt.get(), "v1_" + originalName);
                } else {
                    System.out.println("⚠️ Tramite no encontrado para id: " + tramiteId + ". Usando ruta genérica.");
                    key = "uploads/" + tramiteId + "/" + UUID.randomUUID().toString().substring(0, 8) + "_" + originalName;
                }
            } else {
                key = UUID.randomUUID().toString() + dotExt;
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
    public ResponseEntity<?> uploadCliente(
            @RequestParam("file") MultipartFile file,
            @RequestParam("tramiteId") String tramiteId,
            @AuthenticationPrincipal Usuario usuario) {
        String originalName = file.getOriginalFilename();
        System.out.println("📤 Iniciando subida de cliente para tramiteId: " + tramiteId + ", archivo: " + originalName);
        try {
            if (file.getSize() > MAX_FILE_BYTES) {
                return ResponseEntity.badRequest().body("El archivo supera el límite de tamaño permitido de 100MB.");
            }
            if (!FileMediaUtils.isAllowedUploadExtension(originalName)) {
                return ResponseEntity.badRequest().body("Formato de archivo no permitido.");
            }

            Tramite tramite = tramiteRepository.findById(tramiteId)
                    .orElseThrow(() -> new ResourceNotFoundException("Tramite", "id", tramiteId));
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

    /**
     * Endpoint de previsualización inline para PDF, imágenes y video (sirve bytes directos con MIME real).
     */
    @GetMapping("/preview/**")
    public ResponseEntity<?> preview(HttpServletRequest request, @AuthenticationPrincipal Usuario usuario) {
        try {
            String key = extractWildcardKey(request, "/preview/");
            Optional<DocumentoVersionado> docOpt = documentoRepository.findById(key);
            String resolvedFilename = key;
            String fallbackMime = null;

            if (docOpt.isPresent()) {
                DocumentoVersionado doc = docOpt.get();
                if (usuario != null && !permissionService.hasPermission(doc, usuario, "READ")) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Acceso denegado a este documento.");
                }
                resolvedFilename = doc.getNombreOriginal();
                fallbackMime = doc.getTipoMime();
                DocumentoVersionado.Revision revision = resolveCurrentRevision(doc);
                if (revision != null && revision.getS3Key() != null) {
                    key = revision.getS3Key();
                }
            }

            byte[] fileBytes = s3StorageService.downloadFile(key);
            String contentType = FileMediaUtils.resolveContentType(resolvedFilename, fallbackMime);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.parseMediaType(contentType));
            headers.setContentDisposition(ContentDisposition.inline()
                    .filename(resolvedFilename.contains("/") ? resolvedFilename.substring(resolvedFilename.lastIndexOf('/') + 1) : resolvedFilename, StandardCharsets.UTF_8)
                    .build());
            return new ResponseEntity<>(fileBytes, headers, HttpStatus.OK);
        } catch (Exception e) {
            System.err.println("❌ Error en preview archivo: " + e.getMessage());
            return ResponseEntity.notFound().build();
        }
    }

    @GetMapping("/download/**")
    public ResponseEntity<?> download(HttpServletRequest request) {
        try {
            String key = extractWildcardKey(request, "/download/");
            String resolvedFilename = key;
            String fallbackMime = null;

            // Intentar resolver si la clave es el ID de un DocumentoVersionado en MongoDB
            Optional<DocumentoVersionado> docOpt = documentoRepository.findById(key);
            if (docOpt.isPresent()) {
                DocumentoVersionado doc = docOpt.get();
                resolvedFilename = doc.getNombreOriginal();
                fallbackMime = doc.getTipoMime();
                DocumentoVersionado.Revision revision = resolveCurrentRevision(doc);
                if (revision != null && revision.getS3Key() != null) {
                    System.out.println("🔄 Resolviendo documento ID: " + key + " a clave S3: " + revision.getS3Key());
                    key = revision.getS3Key();
                }
            }

            // Si estamos en modo simulado (desarrollo local sin AWS real), servimos el archivo directamente desde el disco
            if (s3StorageService.isMockMode()) {
                java.nio.file.Path targetPath = java.nio.file.Paths.get("uploads", key);
                if (java.nio.file.Files.exists(targetPath)) {
                    byte[] fileBytes = java.nio.file.Files.readAllBytes(targetPath);
                    String contentType = FileMediaUtils.resolveContentType(resolvedFilename, fallbackMime);
                    System.out.println("✅ [MOCK] Sirviendo archivo localmente: " + targetPath.toAbsolutePath());
                    return ResponseEntity.ok()
                            .contentType(MediaType.parseMediaType(contentType))
                            .body(fileBytes);
                } else {
                    System.err.println("❌ [MOCK] Archivo no encontrado en disco local: " + targetPath.toAbsolutePath());
                    return ResponseEntity.notFound().build();
                }
            }

            // Generar URL prefirmada temporal
            String presignedUrl = s3StorageService.generatePresignedUrl(key);
            
            // Redirigir al cliente a la URL de S3 directamente (HTTP 302)
            return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(presignedUrl)).build();
        } catch (Exception e) {
            System.err.println("❌ Error en download S3: " + e.getMessage());
            return ResponseEntity.notFound().build();
        }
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
    public ResponseEntity<?> testS3() {
        try {
            boolean mock = s3StorageService.isMockMode();
            String testKey = "_test/ping-" + System.currentTimeMillis() + ".txt";
            if (!mock) {
                s3StorageService.uploadFile(testKey, "test".getBytes(), "text/plain");
                s3StorageService.deleteFile(testKey);
            }
            return ResponseEntity.ok(java.util.Map.of(
                "s3_status", mock ? "MOCK_MODE" : "CONNECTED",
                "mock", mock,
                "test_upload", mock ? "skipped" : "success"
            ));
        } catch (Exception e) {
            return ResponseEntity.status(500).body(java.util.Map.of(
                "s3_status", "ERROR",
                "error", e.getMessage()
            ));
        }
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ArchivoResponse {
        private String id;
        private String documentoId;
        private String nombre;
        private String tipo;
        private long tamano;
        private Instant subidoEn;
        private String url;
    }
}
