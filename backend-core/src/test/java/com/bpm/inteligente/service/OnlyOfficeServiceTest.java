package com.bpm.inteligente.service;

import com.bpm.inteligente.controller.OnlyOfficeController;
import com.bpm.inteligente.domain.DocumentoVersionado;
import com.bpm.inteligente.domain.PermisoDocumento;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.repository.DocumentoVersionadoRepository;
import com.bpm.inteligente.repository.TramiteRepository;
import com.bpm.inteligente.repository.UsuarioRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OnlyOfficeServiceTest {

    @Mock private DocumentoVersionadoRepository documentoRepo;
    @Mock private TramiteRepository tramiteRepo;
    @Mock private UsuarioRepository usuarioRepo;
    @Mock private S3StorageService s3StorageService;
    @Mock private S3KeyBuilderService s3KeyBuilder;
    @Mock private AuditService auditService;

    @Test
    void createBlankOfficeTemplatesProduceValidOoxmlBytes() {
        DocumentoPermissionService permService = new DocumentoPermissionService(tramiteRepo);
        OnlyOfficeService svc = new OnlyOfficeService(
                documentoRepo, tramiteRepo, usuarioRepo, permService, s3StorageService, s3KeyBuilder, auditService);

        byte[] docx = svc.createBlankWordBytes("Contrato_Servicio.docx");
        byte[] xlsx = svc.createBlankExcelBytes("Presupuesto.xlsx");
        byte[] pptx = svc.createBlankPowerPointBytes("Presentacion.pptx");

        assertTrue(docx.length > 500 && docx[0] == 'P' && docx[1] == 'K');
        assertTrue(xlsx.length > 500 && xlsx[0] == 'P' && xlsx[1] == 'K');
        assertTrue(pptx.length > 500 && pptx[0] == 'P' && pptx[1] == 'K');
    }

    @Test
    void buildEditorConfigSignsValidOnlyOfficeJwtAndRespectsAcl() {
        DocumentoPermissionService permService = new DocumentoPermissionService(tramiteRepo);
        OnlyOfficeService svc = new OnlyOfficeService(
                documentoRepo, tramiteRepo, usuarioRepo, permService, s3StorageService, s3KeyBuilder, auditService);

        ReflectionTestUtils.setField(svc, "onlyOfficeEnabled", true);
        ReflectionTestUtils.setField(svc, "serverUrl", "http://localhost:8081");
        ReflectionTestUtils.setField(svc, "internalServerUrl", "http://localhost:8081");
        ReflectionTestUtils.setField(svc, "jwtSecret", "bpm_onlyoffice_jwt_secret_2026_super_seguro_12345");
        ReflectionTestUtils.setField(svc, "backendInternalUrl", "http://host.docker.internal:8080");

        DocumentoVersionado doc = DocumentoVersionado.builder()
                .id("doc-123")
                .tenantId("tenant-1")
                .nombreOriginal("Acta_Prueba.docx")
                .versionActual(2)
                .clasificacion("GENERAL")
                .permisos(List.of(
                        PermisoDocumento.builder().tipoSujeto("ROLE").sujetoId("FUNCIONARIO").nivel("WRITE").build(),
                        PermisoDocumento.builder().tipoSujeto("USER").sujetoId("user-ro").nivel("READ").build()
                ))
                .build();

        Usuario readOnlyUser = Usuario.builder()
                .id("user-ro")
                .tenantId("tenant-1")
                .nombre("Ana")
                .apellido("Lectora")
                .email("ana@cre.bo")
                .rol(RolUsuario.FUNCIONARIO)
                .build();

        when(documentoRepo.findById("doc-123")).thenReturn(Optional.of(doc));

        Map<String, Object> result = svc.buildEditorConfig("doc-123", readOnlyUser);
        assertEquals(true, result.get("readOnly"));
        assertEquals("READ", result.get("effectiveLevel"));

        @SuppressWarnings("unchecked")
        Map<String, Object> config = (Map<String, Object>) result.get("config");
        String token = (String) config.get("token");
        assertNotNull(token);
        assertTrue(svc.validateOnlyOfficeToken("Bearer " + token, null));
        assertTrue(svc.validateOnlyOfficeToken("Bearer " + token, null, "doc-123", false));
        // Token issued for doc-123 must be rejected on doc-other and on write callbacks when read-only
        assertFalse(svc.validateOnlyOfficeToken("Bearer " + token, null, "doc-other", false));
        assertFalse(svc.validateOnlyOfficeToken("Bearer " + token, null, "doc-123", true));
        assertFalse(svc.validateOnlyOfficeToken("Bearer invalid.jwt.token", null));

        OnlyOfficeController controller = new OnlyOfficeController(svc);
        assertEquals(HttpStatus.UNAUTHORIZED, controller.downloadForOnlyOffice("doc-other", "Bearer " + token).getStatusCode());
        ResponseEntity<Map<String, Object>> roCallback = controller.callback(
                Map.of("status", 2, "key", "doc-123-v2"), "doc-123", "Bearer " + token);
        assertEquals(HttpStatus.UNAUTHORIZED, roCallback.getStatusCode());
        ResponseEntity<Map<String, Object>> crossDocCallback = controller.callback(
                Map.of("status", 2, "key", "doc-other-v1"), "doc-other", "Bearer " + token);
        assertEquals(HttpStatus.UNAUTHORIZED, crossDocCallback.getStatusCode());
    }
}
