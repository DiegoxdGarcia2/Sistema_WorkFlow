package com.bpm.inteligente.security;

import com.bpm.inteligente.config.TenantContext;
import com.bpm.inteligente.controller.ArchivoController;
import com.bpm.inteligente.domain.*;
import com.bpm.inteligente.domain.enums.EstadoRegistro;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.dto.AiCommandDTO;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.repository.*;
import com.bpm.inteligente.service.*;
import com.bpm.inteligente.util.FileMediaUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.HandlerMapping;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SecurityHardeningTest {

    @AfterEach
    void clearSecurityAndTenant() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @Test
    void ssrfValidatorBlocksLoopbackMetadataPrivateAndAllowsPublicIp() {
        SsrfUrlValidator validator = new SsrfUrlValidator();

        assertThrows(BusinessRuleException.class, () -> validator.validateExternalWebhookUrl("http://127.0.0.1:8080/internal"));
        assertThrows(BusinessRuleException.class, () -> validator.validateExternalWebhookUrl("http://localhost/admin"));
        assertThrows(BusinessRuleException.class, () -> validator.validateExternalWebhookUrl("http://169.254.169.254/latest/meta-data/"));
        assertThrows(BusinessRuleException.class, () -> validator.validateExternalWebhookUrl("http://10.0.0.5/hook"));
        assertThrows(BusinessRuleException.class, () -> validator.validateExternalWebhookUrl("file:///etc/passwd"));

        assertDoesNotThrow(() -> validator.validateExternalWebhookUrl("https://8.8.8.8/webhook"));
    }

    @Test
    void htmlSanitizerStripsXssVectorsAndKeepsSafeFormatting() {
        HtmlSanitizerService sanitizer = new HtmlSanitizerService();
        String dirty = "<h1>Acta</h1><script>alert(1)</script><p onclick=\"steal()\" style=\"background:url(javascript:alert(2))\">Texto <strong>seguro</strong></p>"
                + "<iframe src=\"https://evil.test\"></iframe>"
                + "<img src=\"data:text/html,<script>alert(3)</script>\">"
                + "<img src=\"data:image/png;base64,iVBORw0KGgo=\">";

        String clean = sanitizer.sanitizeRichHtml(dirty);

        assertFalse(clean.contains("<script"));
        assertFalse(clean.contains("onclick"));
        assertFalse(clean.contains("<iframe"));
        assertFalse(clean.contains("javascript:"));
        assertFalse(clean.contains("data:text/html"));
        assertTrue(clean.contains("<h1>Acta</h1>"));
        assertTrue(clean.contains("<strong>seguro</strong>"));
        assertTrue(clean.contains("data:image/png;base64,iVBORw0KGgo="));
    }

    @Test
    void signedDownloadTokenServiceBindsToExactTargetKey() {
        SignedDownloadTokenService tokenService = new SignedDownloadTokenService();
        ReflectionTestUtils.setField(tokenService, "jwtSecret", "unit_test_secret_key_for_hmac_sha256_dl_ticket_2026");

        String token = tokenService.createToken("tenant-1/tramites/doc.pdf", "tenant-1");
        assertTrue(tokenService.isValidForTarget(token, "tenant-1/tramites/doc.pdf"));
        assertFalse(tokenService.isValidForTarget(token, "tenant-1/tramites/otro.pdf"));
        assertEquals("tenant-1", tokenService.extractTenantId(token));
    }

    @Test
    void fileMediaUtilsBlocksSvgUploadsWhileAllowingOfficeAndRasterImages() {
        assertFalse(FileMediaUtils.isAllowedUploadExtension("xss.svg"));
        assertFalse(FileMediaUtils.isAllowedUploadExtension("script.exe"));
        assertFalse(FileMediaUtils.isAllowedUploadExtension("page.html"));
        assertTrue(FileMediaUtils.isAllowedUploadExtension("contrato.docx"));
        assertTrue(FileMediaUtils.isAllowedUploadExtension("comprobante.png"));
        assertTrue(FileMediaUtils.isAllowedUploadExtension("expediente.pdf"));
    }

    @Test
    void s3StorageServiceBlocksPathTraversalInLocalMode() {
        S3StorageService storage = new S3StorageService(mock(S3Client.class), mock(S3Presigner.class));
        ReflectionTestUtils.setField(storage, "accessKey", "");

        assertThrows(RuntimeException.class, () -> storage.downloadFile("../../etc/passwd"));
    }

    @Test
    void rateLimitingFilterBlocksAfterAuthThreshold() throws Exception {
        RateLimitingFilter filter = new RateLimitingFilter();

        for (int i = 0; i < 15; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/login");
            req.setServletPath("/api/auth/login");
            req.setRemoteAddr("203.0.113.10");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }

        MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/api/auth/login");
        blockedReq.setServletPath("/api/auth/login");
        blockedReq.setRemoteAddr("203.0.113.10");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, new MockFilterChain());
        assertEquals(429, blockedRes.getStatus());
    }

    @Test
    void rateLimitingFilterIgnoresBiKeyOutsideBiPathsUsesRightmostXffAndLimitsChatbot() throws Exception {
        RateLimitingFilter filter = new RateLimitingFilter();

        // Spoofing X-BI-Api-Key and prepending fake X-Forwarded-For IPs must NOT bypass /api/auth/ limit
        for (int i = 0; i < 15; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/login");
            req.setServletPath("/api/auth/login");
            req.addHeader("X-BI-Api-Key", "attacker-rotating-key-" + i);
            req.addHeader("X-Forwarded-For", "198.51.100." + i + ", 203.0.113.77");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }
        MockHttpServletRequest blockedAuth = new MockHttpServletRequest("POST", "/api/auth/login");
        blockedAuth.setServletPath("/api/auth/login");
        blockedAuth.addHeader("X-BI-Api-Key", "attacker-rotating-key-99");
        blockedAuth.addHeader("X-Forwarded-For", "198.51.100.99, 203.0.113.77");
        MockHttpServletResponse blockedAuthRes = new MockHttpServletResponse();
        filter.doFilter(blockedAuth, blockedAuthRes, new MockFilterChain());
        assertEquals(429, blockedAuthRes.getStatus());

        // /api/chatbot/ must enforce 30 req/min limit
        for (int i = 0; i < 30; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/chatbot/mensaje");
            req.setServletPath("/api/chatbot/mensaje");
            req.setRemoteAddr("203.0.113.88");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }
        MockHttpServletRequest blockedChat = new MockHttpServletRequest("POST", "/api/chatbot/mensaje");
        blockedChat.setServletPath("/api/chatbot/mensaje");
        blockedChat.setRemoteAddr("203.0.113.88");
        MockHttpServletResponse blockedChatRes = new MockHttpServletResponse();
        filter.doFilter(blockedChat, blockedChatRes, new MockFilterChain());
        assertEquals(429, blockedChatRes.getStatus());
    }

    @Test
    void tenantAccessGuardFailsClosedWhenCurrentTenantBlank() {
        TenantAccessGuard guard = new TenantAccessGuard();
        TenantContext.clear();
        assertThrows(AccessDeniedException.class, () -> guard.requireTenantMatch("tenant-1"));

        TenantContext.setCurrentTenant("   ");
        assertThrows(AccessDeniedException.class, () -> guard.requireTenantMatch("tenant-1"));

        TenantContext.setCurrentTenant("tenant-1");
        assertDoesNotThrow(() -> guard.requireTenantMatch("tenant-1"));
        assertThrows(AccessDeniedException.class, () -> guard.requireTenantMatch("tenant-2"));
    }

    @Test
    void archivoControllerBlocksCrossTenantRawS3KeysCrossTenantTicketAndScopesSync() throws Exception {
        S3StorageService s3 = mock(S3StorageService.class);
        TenantRepository tenantRepo = mock(TenantRepository.class);
        when(tenantRepo.findById("tenant-a")).thenReturn(Optional.of(Tenant.builder().id("tenant-a").nombre("Alpha").build()));
        when(tenantRepo.findById("tenant-b")).thenReturn(Optional.of(Tenant.builder().id("tenant-b").nombre("Beta").build()));
        S3KeyBuilderService keyBuilder = new S3KeyBuilderService(tenantRepo, mock(ClienteRepository.class), mock(PoliticaNegocioRepository.class));

        DocumentoVersionadoRepository docRepo = mock(DocumentoVersionadoRepository.class);
        TramiteRepository tramiteRepo = mock(TramiteRepository.class);
        RegistroActividadRepository regRepo = mock(RegistroActividadRepository.class);
        DocumentoService docService = mock(DocumentoService.class);
        DocumentoPermissionService permService = new DocumentoPermissionService(tramiteRepo);
        SubscriptionQuotaService quotaService = mock(SubscriptionQuotaService.class);
        OnlyOfficeService onlyOfficeService = mock(OnlyOfficeService.class);

        SignedDownloadTokenService tokenService = new SignedDownloadTokenService();
        ReflectionTestUtils.setField(tokenService, "jwtSecret", "unit_test_secret_key_for_hmac_sha256_dl_ticket_2026");

        ArchivoController controller = new ArchivoController(
                s3, keyBuilder, docRepo, tramiteRepo, regRepo, docService, permService, quotaService, onlyOfficeService);
        ReflectionTestUtils.setField(controller, "downloadTokenService", tokenService);

        Usuario userA = Usuario.builder().id("u-a").tenantId("tenant-a").rol(RolUsuario.FUNCIONARIO).build();
        Usuario adminA = Usuario.builder().id("adm-a").tenantId("tenant-a").rol(RolUsuario.ADMINISTRADOR).build();
        Usuario clientA = Usuario.builder().id("u-ca").tenantId("tenant-a").clienteId("cli-a").rol(RolUsuario.CLIENTE).build();

        // 1. Cross-tenant raw S3 key in createDownloadTicket -> 403
        ResponseEntity<Map<String, Object>> badTicket = controller.createDownloadTicket(
                "tenants/Beta/clientes/Juan/secret.pdf", "download", userA);
        assertEquals(HttpStatus.FORBIDDEN, badTicket.getStatusCode());

        // 2. Valid own-tenant raw S3 key with spaces -> URL-encoded %20 in response url
        ResponseEntity<Map<String, Object>> goodTicket = controller.createDownloadTicket(
                "tenants/Alpha/clientes/Juan Perez/contrato final.pdf", "download", userA);
        assertEquals(HttpStatus.OK, goodTicket.getStatusCode());
        String ticketUrl = goodTicket.getBody().get("url").toString();
        assertTrue(ticketUrl.contains("Juan%20Perez/contrato%20final.pdf"));
        assertFalse(ticketUrl.contains(" "));

        // 3. Cross-tenant raw S3 key download/preview -> 403
        MockHttpServletRequest dlReq = new MockHttpServletRequest("GET", "/api/archivos/download/tenants/Beta/secret.pdf");
        dlReq.setAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE, "/api/archivos/download/tenants/Beta/secret.pdf");
        assertEquals(HttpStatus.FORBIDDEN, controller.download(dlReq, null, userA).getStatusCode());
        MockHttpServletRequest prevReq = new MockHttpServletRequest("GET", "/api/archivos/preview/tenants/Beta/secret.pdf");
        prevReq.setAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE, "/api/archivos/preview/tenants/Beta/secret.pdf");
        assertEquals(HttpStatus.FORBIDDEN, controller.preview(prevReq, null, userA).getStatusCode());

        // 4. Download with valid ticket whose tokenTenant != doc.tenantId -> 403
        DocumentoVersionado docB = DocumentoVersionado.builder()
                .id("doc-b-1").tenantId("tenant-b").nombreOriginal("b.pdf").estado("ACTIVO").build();
        when(docRepo.findById("doc-b-1")).thenReturn(Optional.of(docB));
        String forgedCrossTenantToken = tokenService.createToken("doc-b-1", "tenant-a");
        MockHttpServletRequest ticketDlReq = new MockHttpServletRequest("GET", "/api/archivos/download/doc-b-1");
        ticketDlReq.setAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE, "/api/archivos/download/doc-b-1");
        assertEquals(HttpStatus.FORBIDDEN, controller.download(ticketDlReq, forgedCrossTenantToken, null).getStatusCode());

        // 5. Upload to cross-tenant tramite or another client's tramite -> 403
        when(tramiteRepo.findById("tr-b")).thenReturn(Optional.of(Tramite.builder().id("tr-b").tenantId("tenant-b").clienteId("cli-b").build()));
        when(tramiteRepo.findById("tr-a-other")).thenReturn(Optional.of(Tramite.builder().id("tr-a-other").tenantId("tenant-a").clienteId("cli-other").build()));
        MockMultipartFile pdfFile = new MockMultipartFile("file", "test.pdf", "application/pdf", "PDF".getBytes());
        assertEquals(HttpStatus.FORBIDDEN, controller.upload(pdfFile, "tr-b", userA).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, controller.upload(pdfFile, "tr-a-other", clientA).getStatusCode());

        // 6. syncDocumentsWithS3 scopes listAllObjects to caller tenant prefix and never calls findAll()
        when(s3.isMockMode()).thenReturn(false);
        when(docRepo.findByTenantIdAndEstado("tenant-a", "ACTIVO")).thenReturn(List.of());
        when(regRepo.findByTenantId("tenant-a")).thenReturn(List.of());
        when(s3.listAllObjects("tenants/Alpha/")).thenReturn(List.of("tenants/Alpha/prerrequisitos_temporales/old.pdf"));
        ResponseEntity<?> syncRes = controller.syncDocumentsWithS3(adminA);
        assertEquals(HttpStatus.OK, syncRes.getStatusCode());
        verify(s3).listAllObjects("tenants/Alpha/");
        verify(s3, never()).listAllObjects("");
        verify(regRepo).findByTenantId("tenant-a");
        verify(regRepo, never()).findAll();
        verify(s3).deleteFile("tenants/Alpha/prerrequisitos_temporales/old.pdf");
    }

    @Test
    void aiCommandDtoPreservesGraphContextAndTrackingBlocksAnonymousFuzzyLeak() throws Exception {
        String json = """
                {
                  "politicaId": "pol-1",
                  "instruccion": "Conecta A con B",
                  "contexto": {
                    "nodos": [{"id": "n1", "nombre": "Inicio"}],
                    "conexiones": [{"origenId": "n1", "destinoId": "n2"}],
                    "calles": [{"id": "c1", "nombre": "Ventas"}]
                  }
                }
                """;
        ObjectMapper mapper = new ObjectMapper();
        AiCommandDTO dto = mapper.readValue(json, AiCommandDTO.class);
        assertNotNull(dto.getContexto());
        assertTrue(dto.getContexto().containsKey("nodos"));
        assertTrue(dto.getContexto().containsKey("conexiones"));
        assertTrue(dto.getContexto().containsKey("calles"));

        TramiteRepository tramiteRepo = mock(TramiteRepository.class);
        ClienteRepository clienteRepo = mock(ClienteRepository.class);
        TramiteService tramiteService = new TramiteService(
                tramiteRepo, mock(RegistroActividadRepository.class), mock(PoliticaNegocioService.class),
                mock(DepartamentoRepository.class), mock(UsuarioRepository.class), clienteRepo,
                mock(NotificationService.class), mock(SubscriptionQuotaService.class), mock(DocumentoService.class));

        // Anonymous short term must return empty and never hit clienteRepo fuzzy search
        TenantContext.clear();
        assertTrue(tramiteService.buscarTrackingPorTermino("a").isEmpty());
        verify(clienteRepo, never()).buscarPorTermino(any(), any());

        // Anonymous exact codigoSeguimiento >= 6 chars succeeds
        Tramite tr = Tramite.builder().id("tr-100").tenantId("t-1").codigoSeguimiento("TR-2026-001").build();
        when(tramiteRepo.findByCodigoSeguimientoIgnoreCase("TR-2026-001")).thenReturn(List.of(tr));
        List<Tramite> found = tramiteService.buscarTrackingPorTermino("TR-2026-001");
        assertEquals(1, found.size());
        assertEquals("tr-100", found.get(0).getId());

        // CLIENTE role also cannot run fuzzy search
        Usuario cliUser = Usuario.builder().id("u-c").tenantId("t-1").rol(RolUsuario.CLIENTE).build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                cliUser, null, List.of(new SimpleGrantedAuthority("ROLE_CLIENTE"))));
        TenantContext.setCurrentTenant("t-1");
        assertTrue(tramiteService.buscarTrackingPorTermino("Juan").isEmpty());
        verify(clienteRepo, never()).buscarPorTermino(any(), any());

        // Staff with tenant context uses Pattern.quote on clienteRepo.buscarPorTermino
        Usuario staff = Usuario.builder().id("u-f").tenantId("t-1").rol(RolUsuario.FUNCIONARIO).build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                staff, null, List.of(new SimpleGrantedAuthority("ROLE_FUNCIONARIO"))));
        when(clienteRepo.buscarPorTermino(eq("t-1"), anyString())).thenReturn(List.of());
        tramiteService.buscarTrackingPorTermino("a.*b");
        verify(clienteRepo).buscarPorTermino("t-1", java.util.regex.Pattern.quote("a.*b"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void distributedLockUsesAtomicLuaReleaseAndSlaWatchdogIsolatesFailures() {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        MongoTemplate mongo = mock(MongoTemplate.class);
        DistributedLockService lockService = new DistributedLockService(redis, mongo);

        lockService.release("lock:test", "owner-1");
        verify(redis).execute(any(RedisScript.class), eq(List.of("lock:test")), eq("owner-1"));

        // SlaWatchdogScheduler continues evaluating second item when first item fails
        RegistroActividadRepository regRepo = mock(RegistroActividadRepository.class);
        TramiteRepository trRepo = mock(TramiteRepository.class);
        PoliticaNegocioRepository polRepo = mock(PoliticaNegocioRepository.class);
        NotificationService notif = mock(NotificationService.class);
        SlaWatchdogScheduler watchdog = new SlaWatchdogScheduler(regRepo, trRepo, polRepo, notif);
        ReflectionTestUtils.setField(watchdog, "mongoTemplate", mongo);

        RegistroActividad r1 = RegistroActividad.builder()
                .id("r-fail").tramiteId("tr-1").actividadId("a-1").estado(EstadoRegistro.PENDIENTE)
                .asignadoEn(Instant.now().minusSeconds(6000)).build();
        RegistroActividad r2 = RegistroActividad.builder()
                .id("r-ok").tramiteId("tr-1").actividadId("a-1").estado(EstadoRegistro.PENDIENTE)
                .asignadoEn(Instant.now().minusSeconds(6000)).build();
        Tramite tr = Tramite.builder().id("tr-1").tenantId("t-1").politicaId("pol-1").build();
        PoliticaNegocio pol = PoliticaNegocio.builder().id("pol-1").tenantId("t-1")
                .calles(List.of(Calle.builder().id("c-1").actividades(List.of(
                        Actividad.builder().id("a-1").nombre("Revisar").slaMinutos(10).build())).build()))
                .build();

        when(regRepo.findByEstadoIn(anyList())).thenReturn(List.of(r1, r2));
        when(trRepo.findAllById(any())).thenReturn(List.of(tr));
        when(polRepo.findAllById(any())).thenReturn(List.of(pol));
        when(mongo.updateFirst(any(Query.class), any(Update.class), eq(RegistroActividad.class)))
                .thenThrow(new RuntimeException("Simulated optimistic locking conflict"))
                .thenReturn(com.mongodb.client.result.UpdateResult.acknowledged(1, 1L, null));

        assertDoesNotThrow(watchdog::ejecutarMonitoreoInterno);
        verify(notif, times(1)).enviarAlertaSlaAdministradores(eq(tr), eq("Revisar"), eq(10), anyLong());

        // PoliticaNegocioService enforces tenant match when TenantContext is set
        PoliticaNegocioService polService = new PoliticaNegocioService(
                polRepo, mock(TenantRepository.class), mock(SubscriptionQuotaService.class));
        PoliticaNegocio otherPol = PoliticaNegocio.builder().id("pol-other").tenantId("t-2").nombre("Otro").build();
        when(polRepo.findById("pol-other")).thenReturn(Optional.of(otherPol));
        TenantContext.setCurrentTenant("t-1");
        assertThrows(AccessDeniedException.class, () -> polService.activar("pol-other"));
        assertThrows(AccessDeniedException.class, () -> polService.actualizar("pol-other", otherPol));
    }
}
