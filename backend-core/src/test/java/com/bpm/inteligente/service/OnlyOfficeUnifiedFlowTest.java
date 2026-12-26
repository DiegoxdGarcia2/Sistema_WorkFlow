package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.*;
import com.bpm.inteligente.domain.enums.AccionDocumento;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OnlyOfficeUnifiedFlowTest {

    @Mock private DocumentoVersionadoRepository documentoRepo;
    @Mock private TramiteRepository tramiteRepo;
    @Mock private UsuarioRepository usuarioRepo;
    @Mock private S3StorageService s3StorageService;
    @Mock private S3KeyBuilderService s3KeyBuilder;
    @Mock private AuditService auditService;
    @Mock private DocumentoBorradorRepository borradorRepo;
    @Mock private DocumentoColaborativoRepository colaborativoRepo;
    @Mock private PoliticaNegocioRepository politicaRepo;

    private OnlyOfficeService buildService() {
        DocumentoPermissionService permService = new DocumentoPermissionService(tramiteRepo);
        OnlyOfficeService svc = new OnlyOfficeService(
                documentoRepo, tramiteRepo, usuarioRepo, permService, s3StorageService, s3KeyBuilder, auditService);
        ReflectionTestUtils.setField(svc, "borradorRepo", borradorRepo);
        ReflectionTestUtils.setField(svc, "colaborativoRepo", colaborativoRepo);
        ReflectionTestUtils.setField(svc, "politicaRepo", politicaRepo);
        ReflectionTestUtils.setField(svc, "converterService", new OnlyOfficeConverterService(new HtmlSanitizerService()));
        ReflectionTestUtils.setField(svc, "jwtSecret", "bpm_onlyoffice_jwt_secret_2026_super_seguro_12345");
        ReflectionTestUtils.setField(svc, "serverUrl", "http://localhost:8081");
        ReflectionTestUtils.setField(svc, "internalServerUrl", "http://localhost:8081");
        return svc;
    }

    @Test
    void converterServiceRoundTripsHtmlAndMarkdownToSanitizedDocx() {
        OnlyOfficeConverterService converter = new OnlyOfficeConverterService(new HtmlSanitizerService());

        byte[] docxFromHtml = converter.htmlToDocxBytes(
                "Borrador Oficial",
                "<h1>Resolución</h1><script>alert('xss')</script><p>Texto <b>importante</b></p>");
        assertTrue(docxFromHtml.length > 500 && docxFromHtml[0] == 'P' && docxFromHtml[1] == 'K');

        String htmlBack = converter.docxBytesToSanitizedHtml(docxFromHtml);
        assertTrue(htmlBack.contains("Borrador Oficial"));
        assertTrue(htmlBack.contains("importante"));
        assertFalse(htmlBack.contains("<script"));

        byte[] docxFromMd = converter.markdownToDocxBytes("Notas", "# Encabezado\n- Punto uno");
        String mdHtmlBack = converter.docxBytesToSanitizedHtml(docxFromMd);
        assertTrue(mdHtmlBack.contains("Encabezado"));
        assertTrue(mdHtmlBack.contains("Punto uno"));
    }

    @Test
    void statusMapSignalsTiptapFallbackWhenOnlyOfficeDisabled() {
        OnlyOfficeService svc = buildService();
        ReflectionTestUtils.setField(svc, "onlyOfficeEnabled", false);

        Map<String, Object> status = svc.getStatusMap();
        assertEquals(false, status.get("enabled"));
        assertEquals(false, status.get("onlyofficeAvailable"));
        assertEquals(true, status.get("fallbackToTiptap"));
        assertEquals("ONLYOFFICE_DISABLED", status.get("reason"));
    }

    @Test
    void openOrCreateBorradorOfficeCreatesInitialDraftAndReturnsTiptapFallbackWhenDisabled() {
        OnlyOfficeService svc = buildService();
        ReflectionTestUtils.setField(svc, "onlyOfficeEnabled", false);

        Tramite tramite = Tramite.builder()
                .id("tr-bor-1")
                .tenantId("t-1")
                .politicaId("pol-1")
                .codigoSeguimiento("TR-2026-001")
                .clienteNombre("Juan Pérez")
                .build();
        Usuario func = Usuario.builder()
                .id("u-1")
                .tenantId("t-1")
                .nombre("Luis")
                .apellido("Vega")
                .rol(RolUsuario.FUNCIONARIO)
                .build();

        when(tramiteRepo.findById("tr-bor-1")).thenReturn(Optional.of(tramite));
        when(borradorRepo.findByTramiteId("tr-bor-1")).thenReturn(Optional.empty());
        when(politicaRepo.findById("pol-1")).thenReturn(Optional.of(PoliticaNegocio.builder().id("pol-1").nombre("Licencia").build()));
        when(borradorRepo.save(any(DocumentoBorrador.class))).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> res = svc.openOrCreateBorradorOffice("tr-bor-1", func);

        assertEquals(false, res.get("onlyofficeAvailable"));
        assertEquals(true, res.get("fallbackToTiptap"));
        verify(borradorRepo, atLeastOnce()).save(any(DocumentoBorrador.class));
    }

    @Test
    void openOrCreateNotaOfficeBlocksCrossTenantAndSupportsSameTenantFallback() {
        OnlyOfficeService svc = buildService();
        ReflectionTestUtils.setField(svc, "onlyOfficeEnabled", false);

        DocumentoVersionado baseDoc = DocumentoVersionado.builder()
                .id("doc-nota-1")
                .tenantId("tenant-A")
                .nombreOriginal("Informe.pdf")
                .clasificacion("GENERAL")
                .permisos(List.of(PermisoDocumento.builder().tipoSujeto("ROLE").sujetoId("FUNCIONARIO").nivel("WRITE").build()))
                .build();

        Usuario otherTenantUser = Usuario.builder()
                .id("u-other")
                .tenantId("tenant-B")
                .rol(RolUsuario.FUNCIONARIO)
                .build();

        when(documentoRepo.findById("doc-nota-1")).thenReturn(Optional.of(baseDoc));
        assertThrows(AccessDeniedException.class, () -> svc.openOrCreateNotaOffice("doc-nota-1", otherTenantUser));

        Usuario sameTenantUser = Usuario.builder()
                .id("u-a")
                .tenantId("tenant-A")
                .nombre("Maria")
                .departamentoId("dep-legal")
                .rol(RolUsuario.FUNCIONARIO)
                .build();
        when(colaborativoRepo.findById("doc-nota-1_dep-legal")).thenReturn(Optional.empty());
        when(colaborativoRepo.save(any(DocumentoColaborativo.class))).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> res = svc.openOrCreateNotaOffice("doc-nota-1", sameTenantUser);
        assertEquals(false, res.get("onlyofficeAvailable"));
        assertEquals(true, res.get("fallbackToTiptap"));
        verify(colaborativoRepo, times(1)).save(any(DocumentoColaborativo.class));
    }

    @Test
    void forcesaveCallbackPreservesActiveSessionKey() {
        OnlyOfficeService svc = buildService();
        DocumentoVersionado doc = DocumentoVersionado.builder()
                .id("doc-fs-1")
                .tenantId("t-1")
                .nombreOriginal("Acta.docx")
                .versionActual(1)
                .activeSessionKey("sess-doc-fs-1-v1-abc")
                .historial(new ArrayList<>(List.of(
                        DocumentoVersionado.Revision.builder().version(1).accion(AccionDocumento.CREACION).timestamp(Instant.now()).build()
                )))
                .build();

        when(documentoRepo.findById("doc-fs-1")).thenReturn(Optional.of(doc));
        when(documentoRepo.save(any(DocumentoVersionado.class))).thenAnswer(inv -> inv.getArgument(0));

        // Status 4 (cerrado sin cambios) limpia activeSessionKey
        svc.processCallback(Map.of("status", 4, "key", "sess-doc-fs-1-v1-abc"), "doc-fs-1");
        assertNull(doc.getActiveSessionKey());
    }

    @Test
    void syncHtmlToTramiteOfficeDraftClearsStaleSessionAndForcesaveKeysAndBlocksCrossTenantDraftSync() {
        OnlyOfficeService svc = buildService();
        Tramite tramite = Tramite.builder().id("tr-sync-1").tenantId("t-1").codigoSeguimiento("TR-SYNC-1").build();
        DocumentoBorrador borrador = DocumentoBorrador.builder()
                .id("bor-1").tramiteId("tr-sync-1").nombre("Acta").onlyOfficeDocId("doc-oo-1").build();
        DocumentoVersionado doc = DocumentoVersionado.builder()
                .id("doc-oo-1").tenantId("t-1").tramiteId("tr-sync-1").nombreOriginal("Acta.docx")
                .versionActual(1).estado("ACTIVO")
                .activeSessionKey("stale-session-key")
                .lastForcesaveS3Key("tenants/t1/forcesave_stale.docx")
                .historial(new ArrayList<>())
                .build();

        when(s3KeyBuilder.buildKey(eq(tramite), anyString())).thenReturn("tenants/t1/v2_Acta.docx");
        when(documentoRepo.findById("doc-oo-1")).thenReturn(Optional.of(doc));
        when(documentoRepo.save(any(DocumentoVersionado.class))).thenAnswer(inv -> inv.getArgument(0));

        svc.syncHtmlToTramiteOfficeDraft(tramite, borrador, "<p>Nuevo contenido IA</p>", "Agente IA");

        assertNull(doc.getActiveSessionKey());
        assertNull(doc.getLastForcesaveS3Key());
        assertEquals(2, doc.getVersionActual());

        Usuario crossTenantUser = Usuario.builder().id("u-t2").tenantId("t-2").rol(RolUsuario.FUNCIONARIO).build();
        when(tramiteRepo.findById("tr-sync-1")).thenReturn(Optional.of(tramite));
        assertThrows(AccessDeniedException.class, () -> svc.syncOfficeDraftToBorradorHtml("tr-sync-1", crossTenantUser));
    }
}
