package com.bpm.inteligente.controller;

import com.bpm.inteligente.domain.AuditLog;
import com.bpm.inteligente.domain.DocumentoVersionado;
import com.bpm.inteligente.domain.PermisoDocumento;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.service.DocumentoPermissionService;
import com.bpm.inteligente.service.DocumentoService;
import com.bpm.inteligente.service.S3KeyBuilderService;
import com.bpm.inteligente.service.S3StorageService;
import com.bpm.inteligente.service.SubscriptionQuotaService;
import com.bpm.inteligente.repository.DocumentoVersionadoRepository;
import com.bpm.inteligente.util.FileMediaUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class DocumentoController {

    private final DocumentoService documentoService;
    private final DocumentoPermissionService permissionService;
    private final S3StorageService s3StorageService;
    private final S3KeyBuilderService s3KeyBuilder;
    private final DocumentoVersionadoRepository documentoRepo;

    @Autowired(required = false)
    private SubscriptionQuotaService quotaService;

    @PostMapping("/tramites/{tramiteId}/documentos")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DocumentoVersionado> subirDocumento(
            @PathVariable String tramiteId,
            @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal Usuario usuario) throws IOException {
        
        log.info("REST request to upload document: {} for tramite: {}", file.getOriginalFilename(), tramiteId);
        DocumentoVersionado doc = documentoService.subirDocumento(
                tramiteId,
                file.getOriginalFilename(),
                file.getBytes(),
                file.getContentType(),
                usuario
        );
        return ResponseEntity.ok(doc);
    }

    @PutMapping("/tramites/{tramiteId}/documentos/{documentoId}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DocumentoVersionado> subirNuevaVersion(
            @PathVariable String tramiteId,
            @PathVariable String documentoId,
            @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal Usuario usuario) throws IOException {
        
        log.info("REST request to upload new version of document: {} for tramite: {}", documentoId, tramiteId);
        DocumentoVersionado doc = documentoService.subirNuevaVersion(
                documentoId,
                file.getBytes(),
                file.getContentType(),
                usuario
        );
        return ResponseEntity.ok(doc);
    }

    @GetMapping("/tramites/{tramiteId}/documentos")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<DocumentoVersionado>> listarDocumentos(
            @PathVariable String tramiteId,
            @AuthenticationPrincipal Usuario usuario) {
        
        log.info("REST request to list documents for tramite: {}", tramiteId);
        List<DocumentoVersionado> documentos = documentoService.listarDocumentos(tramiteId, usuario);
        return ResponseEntity.ok(documentos);
    }

    @GetMapping("/tramites/{tramiteId}/documentos/{documentoId}/historial")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<DocumentoVersionado.Revision>> obtenerHistorial(
            @PathVariable String tramiteId,
            @PathVariable String documentoId,
            @AuthenticationPrincipal Usuario usuario) {
        
        log.info("REST request to get history for document: {}", documentoId);
        List<DocumentoVersionado.Revision> historial = documentoService.obtenerHistorial(documentoId, usuario);
        return ResponseEntity.ok(historial);
    }

    @GetMapping("/documentos/{documentoId}/version/{version}/preview")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, String>> obtenerUrlVistaPrevia(
            @PathVariable String documentoId,
            @PathVariable int version,
            @AuthenticationPrincipal Usuario usuario) {
        
        log.info("REST request to get preview URL for document: {}, version: {}", documentoId, version);
        String url = documentoService.obtenerUrlVistaPrevia(documentoId, version, usuario);
        return ResponseEntity.ok(Map.of("url", url));
    }

    @DeleteMapping("/documentos/{documentoId}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DocumentoVersionado> eliminarDocumento(
            @PathVariable String documentoId,
            @AuthenticationPrincipal Usuario usuario) {
        
        log.info("REST request to delete document: {}", documentoId);
        DocumentoVersionado doc = documentoService.eliminarDocumento(documentoId, usuario);
        return ResponseEntity.ok(doc);
    }

    @PostMapping("/tramites/{tramiteId}/documentos/compilar-borrador")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public ResponseEntity<DocumentoVersionado> compilarYArchivarBorrador(
            @PathVariable String tramiteId,
            @AuthenticationPrincipal Usuario usuario) {
        
        log.info("REST request to compile draft to S3 for tramite: {}", tramiteId);
        DocumentoVersionado doc = documentoService.compilarYArchivarDocumentoBorrador(tramiteId, usuario);
        return ResponseEntity.ok(doc);
    }

    @PostMapping("/documentos/upload-general")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public ResponseEntity<DocumentoVersionado> subirDocumentoGeneral(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "tramiteId", required = false) String tramiteId,
            @RequestParam(value = "clasificacion", defaultValue = "GENERAL") String clasificacion,
            @AuthenticationPrincipal Usuario usuario) throws IOException {
        if (tramiteId != null && !tramiteId.isBlank()) {
            return ResponseEntity.ok(documentoService.subirDocumento(
                    tramiteId, file.getOriginalFilename(), file.getBytes(), file.getContentType(), usuario));
        }

        String originalName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "archivo";
        if (!FileMediaUtils.isAllowedUploadExtension(originalName)) {
            throw new com.bpm.inteligente.exception.BusinessRuleException("Extensión de archivo no permitida: " + originalName);
        }
        byte[] bytes = file.getBytes();
        if (quotaService != null) {
            quotaService.validarSubidaStorage(usuario.getTenantId(), bytes.length);
        }
        String mime = FileMediaUtils.resolveContentType(originalName, file.getContentType());
        String s3Key = s3KeyBuilder.buildGeneralKey(usuario.getTenantId(), "general", "v1_" + UUID.randomUUID().toString().substring(0, 6) + "_" + originalName);
        s3StorageService.uploadFile(s3Key, bytes, mime);

        String creatorName = (usuario.getNombre() + " " + (usuario.getApellido() != null ? usuario.getApellido() : "")).trim();
        DocumentoVersionado.Revision rev = DocumentoVersionado.Revision.builder()
                .version(1)
                .s3Key(s3Key)
                .s3Url(s3StorageService.generatePresignedUrl(s3Key))
                .accion(com.bpm.inteligente.domain.enums.AccionDocumento.CREACION)
                .usuarioId(usuario.getId())
                .usuarioNombre(creatorName)
                .rolUsuario(usuario.getRol())
                .timestamp(Instant.now())
                .sha256Hash(FileMediaUtils.sha256Hex(bytes))
                .build();

        DocumentoVersionado doc = DocumentoVersionado.builder()
                .id(UUID.randomUUID().toString())
                .tramiteId(null)
                .tenantId(usuario.getTenantId())
                .nombreOriginal(originalName)
                .tipoMime(mime)
                .tamanoBytes((long) bytes.length)
                .clasificacion(clasificacion.toUpperCase())
                .origen("REPOSITORIO")
                .creadoPorUsuarioId(usuario.getId())
                .departamentoOrigenId(usuario.getDepartamentoId())
                .permisos(permissionService.buildDefaultPermissions(usuario, clasificacion))
                .versionActual(1)
                .historial(new ArrayList<>(List.of(rev)))
                .creadoEn(Instant.now())
                .actualizadoEn(Instant.now())
                .estado("ACTIVO")
                .build();

        return ResponseEntity.ok(documentoRepo.save(doc));
    }

    @GetMapping("/documentos/{documentoId}")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DocumentoVersionado> obtenerDocumento(
            @PathVariable String documentoId,
            @AuthenticationPrincipal Usuario usuario) {
        return ResponseEntity.ok(documentoService.obtenerDocumento(documentoId, usuario));
    }

    @GetMapping("/documentos/{documentoId}/permisos")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> obtenerPermisos(
            @PathVariable String documentoId,
            @AuthenticationPrincipal Usuario usuario) {
        DocumentoVersionado doc = documentoService.obtenerDocumento(documentoId, usuario);
        return ResponseEntity.ok(Map.of(
                "documentoId", doc.getId(),
                "nombreOriginal", doc.getNombreOriginal(),
                "clasificacion", doc.getClasificacion() != null ? doc.getClasificacion() : "GENERAL",
                "permisos", doc.getPermisos() != null ? doc.getPermisos() : List.of(),
                "effectiveLevel", permissionService.getEffectiveLevel(doc, usuario)
        ));
    }

    @PatchMapping("/documentos/{documentoId}/permisos")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DocumentoVersionado> actualizarPermisos(
            @PathVariable String documentoId,
            @RequestBody PermisosRequest body,
            @AuthenticationPrincipal Usuario usuario) {
        return ResponseEntity.ok(documentoService.actualizarPermisos(
                documentoId, body.clasificacion(), body.permisos(), usuario));
    }

    @GetMapping("/documentos/{documentoId}/auditoria")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<AuditLog>> obtenerAuditoriaDocumento(
            @PathVariable String documentoId,
            @AuthenticationPrincipal Usuario usuario) {
        return ResponseEntity.ok(documentoService.obtenerAuditoria(documentoId, usuario));
    }

    public record PermisosRequest(String clasificacion, List<PermisoDocumento> permisos) {}
}
