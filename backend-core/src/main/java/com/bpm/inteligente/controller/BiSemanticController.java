package com.bpm.inteligente.controller;

import com.bpm.inteligente.domain.BiWorkspaceConfig;
import com.bpm.inteligente.security.TenantAccessGuard;
import com.bpm.inteligente.service.BiSemanticService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Endpoints del Hub BI y Conector Power BI en Esquema Estrella (/api/bi/v1/*).
 * Soporta JWT (ADMINISTRADOR / DISENADOR) y API Key dedicada X-BI-Api-Key (BI_READER).
 */
@Slf4j
@RestController
@RequestMapping("/api/bi/v1")
public class BiSemanticController {

    private final BiSemanticService biService;
    private final TenantAccessGuard tenantAccessGuard;
    private final RestTemplate aiRestTemplate;

    @Value("${ai.microservice.url:http://localhost:8000}")
    private String aiMicroserviceUrl;

    @Value("${ai.microservice.secret:dev_secret_local_only}")
    private String aiApiSecret;

    public BiSemanticController(
            BiSemanticService biService,
            TenantAccessGuard tenantAccessGuard,
            @Qualifier("aiRestTemplate") RestTemplate aiRestTemplate) {
        this.biService = biService;
        this.tenantAccessGuard = tenantAccessGuard;
        this.aiRestTemplate = aiRestTemplate;
    }

    @GetMapping("/schema")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'BI_READER')")
    public ResponseEntity<Map<String, Object>> getSchema() {
        return ResponseEntity.ok(biService.getSchemaCatalog());
    }

    @GetMapping("/fact/tramites")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'BI_READER')")
    public ResponseEntity<?> getFactTramites(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String politicaId,
            @RequestParam(required = false) String estado,
            @RequestParam(required = false) String prioridad,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "1000") int size,
            @RequestParam(defaultValue = "json") String format) {
        String tenantId = tenantAccessGuard.requireCurrentTenant();
        List<Map<String, Object>> rows = biService.getFactTramites(
                tenantId, parseInstant(from, true), parseInstant(to, false), politicaId, estado, prioridad);
        return formatDatasetResponse("fact_tramites", rows, page, size, format);
    }

    @GetMapping("/fact/actividades")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'BI_READER')")
    public ResponseEntity<?> getFactActividades(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String politicaId,
            @RequestParam(required = false) String estado,
            @RequestParam(required = false) String departamentoId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "1000") int size,
            @RequestParam(defaultValue = "json") String format) {
        String tenantId = tenantAccessGuard.requireCurrentTenant();
        List<Map<String, Object>> rows = biService.getFactActividades(
                tenantId, parseInstant(from, true), parseInstant(to, false), politicaId, estado, departamentoId);
        return formatDatasetResponse("fact_actividades", rows, page, size, format);
    }

    @GetMapping("/dim/politicas")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'BI_READER')")
    public ResponseEntity<?> getDimPoliticas(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "1000") int size,
            @RequestParam(defaultValue = "json") String format) {
        String tenantId = tenantAccessGuard.requireCurrentTenant();
        return formatDatasetResponse("dim_politicas", biService.getDimPoliticas(tenantId), page, size, format);
    }

    @GetMapping("/dim/departamentos")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'BI_READER')")
    public ResponseEntity<?> getDimDepartamentos(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "1000") int size,
            @RequestParam(defaultValue = "json") String format) {
        String tenantId = tenantAccessGuard.requireCurrentTenant();
        return formatDatasetResponse("dim_departamentos", biService.getDimDepartamentos(tenantId), page, size, format);
    }

    @GetMapping("/dim/usuarios")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'BI_READER')")
    public ResponseEntity<?> getDimUsuarios(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "1000") int size,
            @RequestParam(defaultValue = "json") String format) {
        String tenantId = tenantAccessGuard.requireCurrentTenant();
        return formatDatasetResponse("dim_usuarios", biService.getDimUsuarios(tenantId), page, size, format);
    }

    @GetMapping("/dim/clientes")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'BI_READER')")
    public ResponseEntity<?> getDimClientes(
            Authentication auth,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "1000") int size,
            @RequestParam(defaultValue = "json") String format) {
        String tenantId = tenantAccessGuard.requireCurrentTenant();
        boolean isAdmin = auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMINISTRADOR".equals(a.getAuthority()));
        return formatDatasetResponse("dim_clientes", biService.getDimClientes(tenantId, isAdmin), page, size, format);
    }

    @GetMapping("/dim/calendario")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'BI_READER')")
    public ResponseEntity<?> getDimCalendario(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "1000") int size,
            @RequestParam(defaultValue = "json") String format) {
        tenantAccessGuard.requireCurrentTenant();
        return formatDatasetResponse("dim_calendario",
                biService.getDimCalendario(parseDate(from), parseDate(to)), page, size, format);
    }

    @GetMapping("/kpis/summary")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'BI_READER')")
    public ResponseEntity<Map<String, Object>> getKpisSummary(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String politicaId,
            @RequestParam(required = false) String prioridad) {
        String tenantId = tenantAccessGuard.requireCurrentTenant();
        return ResponseEntity.ok(biService.getKpisSummary(
                tenantId, parseInstant(from, true), parseInstant(to, false), politicaId, prioridad));
    }

    // ── Proxy BI NLP (solo JWT Administrador / Diseñador) ────────────

    @PostMapping("/nlp/query")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    public ResponseEntity<byte[]> nlpQuery(@RequestBody Map<String, Object> body) {
        return forwardBiNlp("/api/ai/nl-to-aggregation", body);
    }

    @PostMapping("/nlp/export-report")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    public ResponseEntity<byte[]> nlpExportReport(@RequestBody Map<String, Object> body) {
        return forwardBiNlp("/api/ai/export-report", body);
    }

    private ResponseEntity<byte[]> forwardBiNlp(String targetPath, Map<String, Object> body) {
        String tenantId = tenantAccessGuard.requireCurrentTenant();
        Map<String, Object> payload = body != null ? new LinkedHashMap<>(body) : new LinkedHashMap<>();
        payload.put("tenantId", tenantId);
        payload.put("tenant_id", tenantId);

        String base = (aiMicroserviceUrl != null && !aiMicroserviceUrl.isBlank())
                ? aiMicroserviceUrl.replaceAll("/+$", "")
                : "http://localhost:8000";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-API-Secret", aiApiSecret != null ? aiApiSecret : "dev_secret_local_only");

        try {
            ResponseEntity<byte[]> resp = aiRestTemplate.exchange(
                    base + targetPath, HttpMethod.POST, new HttpEntity<>(payload, headers), byte[].class);
            HttpHeaders out = new HttpHeaders();
            if (resp.getHeaders().getContentType() != null) {
                out.setContentType(resp.getHeaders().getContentType());
            }
            if (resp.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION) != null) {
                out.set(HttpHeaders.CONTENT_DISPOSITION, resp.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION));
            }
            return new ResponseEntity<>(resp.getBody(), out, resp.getStatusCode());
        } catch (HttpStatusCodeException ex) {
            return ResponseEntity.status(ex.getStatusCode())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(ex.getResponseBodyAsByteArray());
        } catch (Exception e) {
            log.warn("Error contactando motor BI NLP {}: {}", targetPath, e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"message\":\"Servicio analítico BI no disponible temporalmente.\"}".getBytes(StandardCharsets.UTF_8));
        }
    }

    // ── API Keys & Configuración Power BI ────────────────────────────

    @PostMapping("/api-keys")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<Map<String, Object>> createApiKey(
            @RequestBody Map<String, Object> body,
            Authentication auth) {
        String tenantId = tenantAccessGuard.requireCurrentTenant();
        String nombre = body != null && body.get("nombre") != null ? body.get("nombre").toString() : "Power BI Connector";
        Integer expiresDays = body != null && body.get("expiresDays") instanceof Number n ? n.intValue() : 365;
        String user = auth != null ? auth.getName() : "admin";
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(biService.createApiKey(tenantId, nombre, expiresDays, user));
    }

    @GetMapping("/api-keys")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<List<Map<String, Object>>> listApiKeys() {
        String tenantId = tenantAccessGuard.requireCurrentTenant();
        return ResponseEntity.ok(biService.listApiKeys(tenantId));
    }

    @DeleteMapping("/api-keys/{id}")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<Void> revokeApiKey(@PathVariable String id) {
        String tenantId = tenantAccessGuard.requireCurrentTenant();
        biService.revokeApiKey(id, tenantId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/powerbi/config")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    public ResponseEntity<BiWorkspaceConfig> getPowerBiConfig() {
        String tenantId = tenantAccessGuard.requireCurrentTenant();
        return ResponseEntity.ok(biService.getPowerBiConfig(tenantId));
    }

    @PutMapping("/powerbi/config")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<BiWorkspaceConfig> savePowerBiConfig(
            @RequestBody Map<String, Object> body,
            Authentication auth) {
        String tenantId = tenantAccessGuard.requireCurrentTenant();
        String embedUrl = body != null && body.get("embedUrl") != null ? body.get("embedUrl").toString() : "";
        String reportName = body != null && body.get("reportName") != null ? body.get("reportName").toString() : null;
        String workspaceName = body != null && body.get("workspaceName") != null ? body.get("workspaceName").toString() : null;
        Integer refresh = body != null && body.get("autoRefreshMinutes") instanceof Number n ? n.intValue() : 15;
        String user = auth != null ? auth.getName() : "admin";
        return ResponseEntity.ok(biService.savePowerBiConfig(tenantId, embedUrl, reportName, workspaceName, refresh, user));
    }

    @GetMapping("/powerbi/starter-kit")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    public ResponseEntity<byte[]> downloadStarterKit(
            @RequestParam(required = false) String apiBaseUrl,
            HttpServletRequest request) {
        String tenantId = tenantAccessGuard.requireCurrentTenant();
        String resolvedBase = apiBaseUrl;
        if (resolvedBase == null || resolvedBase.isBlank()) {
            String scheme = request.getScheme();
            String host = request.getServerName();
            int port = request.getServerPort();
            boolean defaultPort = ("http".equalsIgnoreCase(scheme) && port == 80)
                    || ("https".equalsIgnoreCase(scheme) && port == 443);
            resolvedBase = scheme + "://" + host + (defaultPort ? "" : ":" + port);
        }
        byte[] zipBytes = biService.generatePowerBiStarterKitZip(resolvedBase, tenantId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"SmartFlow_PowerBI_Starter_Kit.zip\"")
                .body(zipBytes);
    }

    // ── Paginación y Formato JSON / CSV ──────────────────────────────

    private ResponseEntity<?> formatDatasetResponse(
            String tableName, List<Map<String, Object>> allRows, int page, int size, String format) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 5000));
        int total = allRows.size();
        int fromIdx = Math.min(safePage * safeSize, total);
        int toIdx = Math.min(fromIdx + safeSize, total);
        List<Map<String, Object>> slice = allRows.subList(fromIdx, toIdx);

        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Total-Count", String.valueOf(total));
        headers.set("X-Total-Pages", String.valueOf((int) Math.ceil(total / (double) safeSize)));
        headers.set("X-Page", String.valueOf(safePage));
        headers.set("X-Page-Size", String.valueOf(safeSize));

        if ("csv".equalsIgnoreCase(format)) {
            String csv = biService.toCsv(slice);
            headers.setContentType(MediaType.parseMediaType("text/csv; charset=utf-8"));
            headers.set(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + tableName + ".csv\"");
            return new ResponseEntity<>(csv.getBytes(StandardCharsets.UTF_8), headers, HttpStatus.OK);
        }

        return ResponseEntity.ok().headers(headers).body(slice);
    }

    private Instant parseInstant(String raw, boolean startOfDay) {
        if (raw == null || raw.isBlank()) return null;
        String v = raw.trim();
        try {
            if (v.length() == 10) {
                LocalDate d = LocalDate.parse(v);
                return startOfDay
                        ? d.atStartOfDay(ZoneOffset.UTC).toInstant()
                        : d.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().minusMillis(1);
            }
            return Instant.parse(v);
        } catch (Exception e) {
            return null;
        }
    }

    private LocalDate parseDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return LocalDate.parse(raw.trim().substring(0, Math.min(10, raw.trim().length())));
        } catch (Exception e) {
            return null;
        }
    }
}
