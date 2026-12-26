package com.bpm.inteligente.service;

import com.bpm.inteligente.config.TenantContext;
import com.bpm.inteligente.domain.*;
import com.bpm.inteligente.domain.enums.EstadoRegistro;
import com.bpm.inteligente.domain.enums.EstadoTramite;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.repository.*;
import com.bpm.inteligente.security.BiApiKeyAuthenticationFilter;
import com.bpm.inteligente.util.FileMediaUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BiSemanticSecurityAndExportTest {

    @Mock private TramiteRepository tramiteRepo;
    @Mock private RegistroActividadRepository registroRepo;
    @Mock private PoliticaNegocioRepository politicaRepo;
    @Mock private DepartamentoRepository departamentoRepo;
    @Mock private UsuarioRepository usuarioRepo;
    @Mock private ClienteRepository clienteRepo;
    @Mock private BiApiKeyRepository biApiKeyRepo;
    @Mock private BiWorkspaceConfigRepository biWorkspaceConfigRepo;

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    private BiSemanticService buildService() {
        return new BiSemanticService(
                tramiteRepo, registroRepo, politicaRepo, departamentoRepo,
                usuarioRepo, clienteRepo, biApiKeyRepo, biWorkspaceConfigRepo);
    }

    @Test
    void biApiKeyFilterAuthenticatesTenantAndRejectsExpiredKeys() throws Exception {
        BiApiKeyAuthenticationFilter filter = new BiApiKeyAuthenticationFilter(biApiKeyRepo);
        String validSecret = "sfbi_test_secret_123456";
        String validHash = FileMediaUtils.sha256Hex(validSecret.getBytes(StandardCharsets.UTF_8));

        BiApiKey activeKey = BiApiKey.builder()
                .id("key-1").tenantId("tenant-bi").keyHash(validHash).activo(true)
                .expiraEn(Instant.now().plusSeconds(3600))
                .build();
        when(biApiKeyRepo.findByKeyHashAndActivoTrue(validHash)).thenReturn(Optional.of(activeKey));
        when(biApiKeyRepo.save(any())).thenReturn(activeKey);

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/bi/v1/fact/tramites");
        req.setServletPath("/api/bi/v1/fact/tramites");
        req.addHeader(BiApiKeyAuthenticationFilter.HEADER_NAME, validSecret);
        MockHttpServletResponse res = new MockHttpServletResponse();

        final String[] capturedTenantInsideChain = new String[1];
        filter.doFilter(req, res, (request, response) -> {
            capturedTenantInsideChain[0] = TenantContext.getCurrentTenant();
            assertNotNull(SecurityContextHolder.getContext().getAuthentication());
            assertTrue(SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                    .anyMatch(a -> "ROLE_BI_READER".equals(a.getAuthority())));
        });

        assertEquals("tenant-bi", capturedTenantInsideChain[0]);
        assertNull(TenantContext.getCurrentTenant());

        // Expired key should NOT authenticate
        SecurityContextHolder.clearContext();
        BiApiKey expiredKey = BiApiKey.builder()
                .id("key-exp").tenantId("tenant-bi").keyHash(validHash).activo(true)
                .expiraEn(Instant.now().minusSeconds(60))
                .build();
        when(biApiKeyRepo.findByKeyHashAndActivoTrue(validHash)).thenReturn(Optional.of(expiredKey));
        filter.doFilter(req, res, new MockFilterChain());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void dimUsuariosHidesPasswordsEmailsAndRevokeBlocksCrossTenant() {
        BiSemanticService svc = buildService();
        when(usuarioRepo.findByTenantId("t-1")).thenReturn(List.of(
                Usuario.builder()
                        .id("u-1").tenantId("t-1").nombre("Carlos").apellido("Mendez")
                        .email("carlos@empresa.bo").password("$2a$10$secret").telefono("70011223")
                        .rol(RolUsuario.FUNCIONARIO).cargo("Analista").departamentoId("dep-1").activo(true)
                        .build()
        ));

        List<Map<String, Object>> dimUsers = svc.getDimUsuarios("t-1");
        assertEquals(1, dimUsers.size());
        assertFalse(dimUsers.get(0).containsKey("password"));
        assertFalse(dimUsers.get(0).containsKey("email"));
        assertFalse(dimUsers.get(0).containsKey("telefono"));
        assertEquals("Carlos Mendez", dimUsers.get(0).get("nombreCompleto"));

        when(biApiKeyRepo.findById("k-other")).thenReturn(Optional.of(
                BiApiKey.builder().id("k-other").tenantId("t-2").build()));
        assertThrows(AccessDeniedException.class, () -> svc.revokeApiKey("k-other", "t-1"));
    }

    @Test
    void savePowerBiConfigValidatesDomainAndStarterKitZipContainsFourFiles() throws Exception {
        BiSemanticService svc = buildService();
        assertThrows(BusinessRuleException.class, () ->
                svc.savePowerBiConfig("t-1", "https://evil.example.com/embed", "Rep", "WS", 15, "admin"));

        when(biWorkspaceConfigRepo.findByTenantId("t-1")).thenReturn(Optional.empty());
        when(biWorkspaceConfigRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        BiWorkspaceConfig saved = svc.savePowerBiConfig(
                "t-1", "https://app.powerbi.com/view?r=abc123", "Tablero SLA", "Ops", 30, "admin");
        assertEquals("https://app.powerbi.com/view?r=abc123", saved.getEmbedUrl());

        byte[] zip = svc.generatePowerBiStarterKitZip("https://bpm.empresa.bo", "t-1");
        assertTrue(zip.length > 500);
        String pqContent = null;
        String readmeContent = null;
        Set<String> entryNames = new HashSet<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryNames.add(entry.getName());
                if ("SmartFlow_BI_Connector.pq".equals(entry.getName())) {
                    pqContent = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                } else if ("README_PowerBI_Setup.md".equals(entry.getName())) {
                    readmeContent = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        assertTrue(entryNames.contains("SmartFlow_BI_Connector.pq"));
        assertTrue(entryNames.contains("SmartFlow_BI.pbids"));
        assertTrue(entryNames.contains("DAX_Measures.dax"));
        assertTrue(entryNames.contains("README_PowerBI_Setup.md"));

        assertNotNull(pqContent);
        assertTrue(pqContent.contains("RelativePath"));
        assertTrue(pqContent.contains("Query = [page ="));
        assertTrue(pqContent.contains("List.Generate"));
        assertTrue(pqContent.contains("Table.TransformColumnTypes"));
        assertNotNull(readmeContent);
        assertTrue(readmeContent.contains("X-BI-Api-Key"));

        List<Map<String, Object>> cal = svc.getDimCalendario(null, null);
        assertTrue(cal.size() >= 1096, "dim_calendario default window must cover >= 1095 days");
    }

    @Test
    void biApiKeyFilterDebouncesLastUsedTimestampWithinFiveMinutes() throws Exception {
        BiApiKeyAuthenticationFilter filter = new BiApiKeyAuthenticationFilter(biApiKeyRepo);
        String validSecret = "sfbi_debounce_secret_123";
        String validHash = FileMediaUtils.sha256Hex(validSecret.getBytes(StandardCharsets.UTF_8));

        BiApiKey recentKey = BiApiKey.builder()
                .id("key-recent").tenantId("tenant-bi").keyHash(validHash).activo(true)
                .expiraEn(Instant.now().plusSeconds(3600))
                .ultimoUsoEn(Instant.now().minusSeconds(60))
                .build();
        when(biApiKeyRepo.findByKeyHashAndActivoTrue(validHash)).thenReturn(Optional.of(recentKey));

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/bi/v1/fact/tramites");
        req.setServletPath("/api/bi/v1/fact/tramites");
        req.addHeader(BiApiKeyAuthenticationFilter.HEADER_NAME, validSecret);
        filter.doFilter(req, new MockHttpServletResponse(), new MockFilterChain());

        verify(biApiKeyRepo, never()).save(any());
    }

    @Test
    void csvExportEscapesRfc4180QuotesAndCommasAndKpisComputeRealMetrics() {
        BiSemanticService svc = buildService();
        String csv = svc.toCsv(List.of(
                new LinkedHashMap<>(Map.of("politica", "Pago \"Express\", VIP", "estado", "COMPLETADO"))
        ));
        assertTrue(csv.contains("\"Pago \"\"Express\"\", VIP\""));

        when(tramiteRepo.findByTenantId("t-1")).thenReturn(List.of(
                Tramite.builder().id("tr-1").tenantId("t-1").politicaId("pol-1").estado(EstadoTramite.COMPLETADO)
                        .iniciadoEn(Instant.now().minusSeconds(7200)).finalizadoEn(Instant.now()).slaBreached(false).build()
        ));
        when(politicaRepo.findByTenantId("t-1")).thenReturn(List.of(
                PoliticaNegocio.builder().id("pol-1").tenantId("t-1").nombre("Crédito PyME").build()
        ));
        when(departamentoRepo.findByTenantId("t-1")).thenReturn(List.of(
                Departamento.builder().id("dep-1").tenantId("t-1").nombre("Riesgos").build()
        ));
        when(registroRepo.findByTramiteIdIn(List.of("tr-1"))).thenReturn(List.of(
                RegistroActividad.builder().id("r-1").tramiteId("tr-1").tenantId("t-1").politicaId("pol-1")
                        .departamentoId("dep-1").estado(EstadoRegistro.HECHO).duracionSegundos(3600L)
                        .tiempoEsperaSegundos(300L).costoHoraSnapshotBs(60.0).cumpleSla(true).build()
        ));

        Map<String, Object> kpis = svc.getKpisSummary("t-1", null, null, null, null);
        assertEquals(1L, kpis.get("totalTramites"));
        assertEquals(100.0, kpis.get("slaCompliancePct"));
        assertEquals(60.0, kpis.get("totalLaborCostBob"));
    }
}
