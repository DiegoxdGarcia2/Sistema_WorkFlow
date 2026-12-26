package com.bpm.inteligente.controller;

import com.bpm.inteligente.domain.DocumentoVersionado;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.service.DocumentoService;
import com.bpm.inteligente.service.OnlyOfficeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Endpoints REST de integración con ONLYOFFICE Document Server.
 */
@Slf4j
@RestController
@RequestMapping("/api/onlyoffice")
@RequiredArgsConstructor
public class OnlyOfficeController {

    private final OnlyOfficeService onlyOfficeService;

    @Autowired(required = false)
    private DocumentoService documentoService;

    @GetMapping("/status")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Map<String, Object>> status() {
        return ResponseEntity.ok(onlyOfficeService.getStatusMap());
    }

    @GetMapping("/config/{documentoId}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public ResponseEntity<Map<String, Object>> getConfig(
            @PathVariable String documentoId,
            @AuthenticationPrincipal Usuario usuario) {
        return ResponseEntity.ok(onlyOfficeService.buildEditorConfig(documentoId, usuario));
    }

    /**
     * Endpoint consumido directamente por el contenedor ONLYOFFICE para obtener el binario del documento.
     * Protegido mediante JWT firmado con ONLYOFFICE_JWT_SECRET.
     */
    @GetMapping("/download/{documentoId}")
    public ResponseEntity<byte[]> downloadForOnlyOffice(
            @PathVariable String documentoId,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        if (!onlyOfficeService.validateOnlyOfficeToken(authHeader, null, documentoId, false)) {
            log.warn("Intento de descarga ONLYOFFICE sin token JWT válido para documento {}", documentoId);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        OnlyOfficeService.DocumentPayload payload = onlyOfficeService.downloadForOnlyOffice(documentoId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(payload.contentType()));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(payload.filename(), StandardCharsets.UTF_8)
                .build());
        return new ResponseEntity<>(payload.bytes(), headers, HttpStatus.OK);
    }

    /**
     * Webhook invocado por ONLYOFFICE cuando los usuarios guardan/cierran el editor colaborativo.
     */
    @PostMapping("/callback")
    public ResponseEntity<Map<String, Object>> callback(
            @RequestBody Map<String, Object> body,
            @RequestParam(value = "docId", required = false) String docId,
            @RequestHeader(value = "Authorization", required = false) String authHeader) {
        String bodyToken = body != null && body.get("token") != null ? body.get("token").toString() : null;
        String effectiveDocId = (docId != null && !docId.isBlank()) ? docId
                : (body != null && body.get("key") != null ? onlyOfficeService.extractDocumentoIdFromKey(body.get("key").toString()) : null);
        boolean requireWrite = body != null && body.get("status") instanceof Number n
                && (n.intValue() == 2 || n.intValue() == 6);
        if (!onlyOfficeService.validateOnlyOfficeToken(authHeader, bodyToken, effectiveDocId, requireWrite)) {
            log.warn("Callback ONLYOFFICE rechazado por JWT inválido o sin permisos para docId={}.", effectiveDocId);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", 1));
        }

        try {
            onlyOfficeService.processCallback(body, docId);
            return ResponseEntity.ok(Map.of("error", 0));
        } catch (Exception e) {
            log.error("Error procesando callback de ONLYOFFICE: {}", e.getMessage(), e);
            return ResponseEntity.ok(Map.of("error", 1));
        }
    }

    @PostMapping("/create-blank")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public ResponseEntity<DocumentoVersionado> createBlank(
            @RequestParam(value = "tipo", defaultValue = "word") String tipo,
            @RequestParam(value = "nombre", required = false) String nombre,
            @RequestParam(value = "tramiteId", required = false) String tramiteId,
            @RequestParam(value = "clasificacion", required = false) String clasificacion,
            @AuthenticationPrincipal Usuario usuario) {
        DocumentoVersionado created = onlyOfficeService.createBlankDocument(tipo, nombre, tramiteId, clasificacion, usuario);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/tramite/{tramiteId}/borrador-office")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public ResponseEntity<Map<String, Object>> openOrCreateBorradorOffice(
            @PathVariable String tramiteId,
            @AuthenticationPrincipal Usuario usuario) {
        return ResponseEntity.ok(onlyOfficeService.openOrCreateBorradorOffice(tramiteId, usuario));
    }

    @PostMapping("/tramite/{tramiteId}/compilar-pdf")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public ResponseEntity<DocumentoVersionado> compilarBorradorOfficePdf(
            @PathVariable String tramiteId,
            @AuthenticationPrincipal Usuario usuario) {
        onlyOfficeService.syncOfficeDraftToBorradorHtml(tramiteId, usuario);
        return ResponseEntity.ok(documentoService.compilarYArchivarDocumentoBorrador(tramiteId, usuario));
    }

    @PostMapping("/documento/{documentoId}/nota-office")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public ResponseEntity<Map<String, Object>> openOrCreateNotaOffice(
            @PathVariable String documentoId,
            @AuthenticationPrincipal Usuario usuario) {
        return ResponseEntity.ok(onlyOfficeService.openOrCreateNotaOffice(documentoId, usuario));
    }
}
