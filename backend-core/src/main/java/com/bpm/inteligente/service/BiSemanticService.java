package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.*;
import com.bpm.inteligente.domain.enums.EstadoRegistro;
import com.bpm.inteligente.domain.enums.EstadoTramite;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.exception.ResourceNotFoundException;
import com.bpm.inteligente.repository.*;
import com.bpm.inteligente.util.FileMediaUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.WeekFields;
import java.util.*;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Capa Semántica BI en Esquema Estrella (Fact/Dim) y Gestión de Conectividad Power BI.
 * Todas las consultas garantizan aislamiento multi-tenant estricto.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BiSemanticService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter KEY_FMT = DateTimeFormatter.BASIC_ISO_DATE;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final TramiteRepository tramiteRepo;
    private final RegistroActividadRepository registroRepo;
    private final PoliticaNegocioRepository politicaRepo;
    private final DepartamentoRepository departamentoRepo;
    private final UsuarioRepository usuarioRepo;
    private final ClienteRepository clienteRepo;
    private final BiApiKeyRepository biApiKeyRepo;
    private final BiWorkspaceConfigRepository biWorkspaceConfigRepo;

    // ── Catálogo Semántico (Star Schema) ─────────────────────────────

    public Map<String, Object> getSchemaCatalog() {
        List<Map<String, Object>> tables = List.of(
                tableDef("fact_tramites", "FACT", "Tabla de hechos a nivel de caso/trámite end-to-end.",
                        List.of("tramiteId", "codigoSeguimiento", "politicaId", "politicaNombre", "clienteId", "estado",
                                "prioridad", "iniciadoEn", "finalizadoEn", "fechaKey", "duracionHoras", "costoTotalBob",
                                "totalActividades", "actividadesCompletadas", "slaBreached")),
                tableDef("fact_actividades", "FACT", "Tabla de hechos granular por actividad/tarea BPM con snapshots SLA y costos.",
                        List.of("registroId", "tramiteId", "politicaId", "calleId", "actividadId", "actividadNombre",
                                "departamentoId", "ejecutadoPorId", "estado", "prioridad", "asignadoEn", "tomadoEn",
                                "completadoEn", "fechaKey", "duracionSegundos", "tiempoEsperaSegundos",
                                "slaMinutosSnapshot", "cumpleSla", "slaBreached", "costoHoraSnapshotBs", "costoTotalBs", "fallbackEjecutado")),
                tableDef("dim_politicas", "DIMENSION", "Catálogo de procesos/políticas BPMN publicadas.",
                        List.of("politicaKey", "nombre", "version", "estaActiva", "totalCalles", "totalActividades", "slaPromedioMinutos")),
                tableDef("dim_departamentos", "DIMENSION", "Unidades organizacionales y carriles de atención.",
                        List.of("departamentoKey", "nombre", "descripcion")),
                tableDef("dim_usuarios", "DIMENSION", "Directorio operativo anonimizado de funcionarios (sin contraseñas ni correo).",
                        List.of("usuarioKey", "nombreCompleto", "rol", "cargo", "departamentoId", "activo")),
                tableDef("dim_clientes", "DIMENSION", "Dimensión de solicitantes/clientes del tenant.",
                        List.of("clienteKey", "nombreCompleto", "ci", "correo", "tenantId")),
                tableDef("dim_calendario", "DIMENSION", "Dimensión temporal diaria para jerarquías Año/Trimestre/Mes/Semana en DAX.",
                        List.of("fechaKey", "fecha", "anio", "trimestre", "mes", "nombreMes", "semanaAnio", "diaMes", "diaSemana", "esFinDeSemana"))
        );
        return Map.of(
                "version", "1.0.0",
                "model", "SmartFlow Star Schema",
                "tables", tables
        );
    }

    private Map<String, Object> tableDef(String name, String kind, String desc, List<String> columns) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("kind", kind);
        m.put("description", desc);
        m.put("columns", columns);
        return m;
    }

    // ── Fact & Dim Queries ───────────────────────────────────────────

    public List<Map<String, Object>> getFactTramites(
            String tenantId, Instant from, Instant to, String politicaId, String estado, String prioridad) {

        List<Tramite> tramites = tramiteRepo.findByTenantId(tenantId);
        Map<String, String> politicaNombres = politicaRepo.findByTenantId(tenantId).stream()
                .collect(Collectors.toMap(PoliticaNegocio::getId, PoliticaNegocio::getNombre, (a, b) -> a));

        List<String> tramiteIds = tramites.stream().map(Tramite::getId).toList();
        Map<String, List<RegistroActividad>> regsByTramite = tramiteIds.isEmpty()
                ? Map.of()
                : registroRepo.findByTramiteIdIn(tramiteIds).stream()
                        .collect(Collectors.groupingBy(RegistroActividad::getTramiteId));

        Instant now = Instant.now();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Tramite t : tramites) {
            Instant refDate = t.getIniciadoEn() != null ? t.getIniciadoEn() : t.getActualizadoEn();
            if (from != null && (refDate == null || refDate.isBefore(from))) continue;
            if (to != null && (refDate == null || refDate.isAfter(to))) continue;
            if (politicaId != null && !politicaId.isBlank() && !Objects.equals(politicaId, t.getPoliticaId())) continue;
            if (estado != null && !estado.isBlank() && (t.getEstado() == null || !t.getEstado().name().equalsIgnoreCase(estado))) continue;

            List<RegistroActividad> regs = regsByTramite.getOrDefault(t.getId(), List.of());
            String tramPrioridad = regs.stream()
                    .map(RegistroActividad::getPrioridad)
                    .filter(Objects::nonNull)
                    .findFirst().orElse("NORMAL");
            if (prioridad != null && !prioridad.isBlank() && !prioridad.equalsIgnoreCase(tramPrioridad)) continue;

            long completadas = regs.stream().filter(r -> r.getEstado() == EstadoRegistro.HECHO).count();
            boolean breached = t.isSlaBreached() || regs.stream().anyMatch(RegistroActividad::isSlaBreached);
            double costoTotal = regs.stream().mapToDouble(this::computeCostoRegistroBob).sum();
            double durHoras = refDate != null
                    ? round2(Math.max(0.0, Duration.between(refDate, t.getFinalizadoEn() != null ? t.getFinalizadoEn() : now).toSeconds() / 3600.0))
                    : 0.0;

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("tramiteId", t.getId());
            row.put("codigoSeguimiento", t.getCodigoSeguimiento());
            row.put("politicaId", t.getPoliticaId());
            row.put("politicaNombre", politicaNombres.getOrDefault(t.getPoliticaId(), t.getPoliticaId()));
            row.put("clienteId", t.getClienteId());
            row.put("estado", t.getEstado() != null ? t.getEstado().name() : "EN_PROGRESO");
            row.put("prioridad", tramPrioridad);
            row.put("iniciadoEn", refDate != null ? refDate.toString() : null);
            row.put("finalizadoEn", t.getFinalizadoEn() != null ? t.getFinalizadoEn().toString() : null);
            row.put("fechaKey", toDateKey(refDate));
            row.put("duracionHoras", durHoras);
            row.put("costoTotalBob", round2(costoTotal));
            row.put("totalActividades", regs.size());
            row.put("actividadesCompletadas", completadas);
            row.put("slaBreached", breached);
            rows.add(row);
        }
        return rows;
    }

    public List<Map<String, Object>> getFactActividades(
            String tenantId, Instant from, Instant to, String politicaId, String estado, String departamentoId) {

        List<Tramite> tramites = tramiteRepo.findByTenantId(tenantId);
        Map<String, Tramite> tramiteMap = tramites.stream().collect(Collectors.toMap(Tramite::getId, t -> t, (a, b) -> a));
        List<String> tramiteIds = new ArrayList<>(tramiteMap.keySet());
        List<RegistroActividad> registros = tramiteIds.isEmpty() ? List.of() : registroRepo.findByTramiteIdIn(tramiteIds);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (RegistroActividad r : registros) {
            if (r.getTenantId() != null && !Objects.equals(tenantId, r.getTenantId())) continue;
            Instant refDate = r.getCompletadoEn() != null ? r.getCompletadoEn() : r.getAsignadoEn();
            if (from != null && (refDate == null || refDate.isBefore(from))) continue;
            if (to != null && (refDate == null || refDate.isAfter(to))) continue;

            Tramite t = tramiteMap.get(r.getTramiteId());
            String polId = r.getPoliticaId() != null ? r.getPoliticaId() : (t != null ? t.getPoliticaId() : null);
            if (politicaId != null && !politicaId.isBlank() && !Objects.equals(politicaId, polId)) continue;
            if (estado != null && !estado.isBlank() && (r.getEstado() == null || !r.getEstado().name().equalsIgnoreCase(estado))) continue;
            if (departamentoId != null && !departamentoId.isBlank() && !Objects.equals(departamentoId, r.getDepartamentoId())) continue;

            long durSeg = resolveDuracionSegundos(r);
            long esperaSeg = resolveEsperaSegundos(r);
            double costoHora = r.getCostoHoraSnapshotBs() != null ? r.getCostoHoraSnapshotBs() : 55.0;
            double costoTotal = round2((durSeg / 3600.0) * costoHora);
            boolean cumpleSla = r.getCumpleSla() != null ? r.getCumpleSla() : !r.isSlaBreached();

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("registroId", r.getId());
            row.put("tramiteId", r.getTramiteId());
            row.put("politicaId", polId);
            row.put("calleId", r.getCalleId());
            row.put("actividadId", r.getActividadId());
            row.put("actividadNombre", r.getActividadNombre());
            row.put("departamentoId", r.getDepartamentoId());
            row.put("ejecutadoPorId", r.getEjecutadoPorId());
            row.put("estado", r.getEstado() != null ? r.getEstado().name() : "PENDIENTE");
            row.put("prioridad", r.getPrioridad() != null ? r.getPrioridad() : "NORMAL");
            row.put("asignadoEn", r.getAsignadoEn() != null ? r.getAsignadoEn().toString() : null);
            row.put("tomadoEn", r.getTomadoEn() != null ? r.getTomadoEn().toString() : null);
            row.put("completadoEn", r.getCompletadoEn() != null ? r.getCompletadoEn().toString() : null);
            row.put("fechaKey", toDateKey(refDate));
            row.put("duracionSegundos", durSeg);
            row.put("tiempoEsperaSegundos", esperaSeg);
            row.put("slaMinutosSnapshot", r.getSlaMinutosSnapshot());
            row.put("cumpleSla", cumpleSla);
            row.put("slaBreached", r.isSlaBreached());
            row.put("costoHoraSnapshotBs", round2(costoHora));
            row.put("costoTotalBs", costoTotal);
            row.put("fallbackEjecutado", r.isFallbackEjecutado());
            rows.add(row);
        }
        return rows;
    }

    public List<Map<String, Object>> getDimPoliticas(String tenantId) {
        return politicaRepo.findByTenantId(tenantId).stream().map(p -> {
            List<Actividad> acts = p.getCalles() != null
                    ? p.getCalles().stream().filter(Objects::nonNull)
                            .flatMap(c -> c.getActividades() != null ? c.getActividades().stream() : java.util.stream.Stream.empty())
                            .filter(Objects::nonNull).toList()
                    : List.of();
            double avgSla = acts.stream()
                    .filter(a -> a.getSlaMinutos() != null && a.getSlaMinutos() > 0)
                    .mapToInt(Actividad::getSlaMinutos).average().orElse(0.0);

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("politicaKey", p.getId());
            row.put("nombre", p.getNombre());
            row.put("version", p.getVersion());
            row.put("estaActiva", p.isEstaActiva());
            row.put("totalCalles", p.getCalles() != null ? p.getCalles().size() : 0);
            row.put("totalActividades", acts.size());
            row.put("slaPromedioMinutos", round2(avgSla));
            return row;
        }).toList();
    }

    public List<Map<String, Object>> getDimDepartamentos(String tenantId) {
        return departamentoRepo.findByTenantId(tenantId).stream().map(d -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("departamentoKey", d.getId());
            row.put("nombre", d.getNombre());
            row.put("descripcion", d.getDescripcion());
            return row;
        }).toList();
    }

    public List<Map<String, Object>> getDimUsuarios(String tenantId) {
        // Proyección estrictamente segura: nunca expone password, email ni teléfono
        return usuarioRepo.findByTenantId(tenantId).stream().map(u -> {
            String fullName = ((u.getNombre() != null ? u.getNombre() : "") + " " +
                    (u.getApellido() != null ? u.getApellido() : "")).trim();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("usuarioKey", u.getId());
            row.put("nombreCompleto", fullName);
            row.put("rol", u.getRol() != null ? u.getRol().name() : "");
            row.put("cargo", u.getCargo());
            row.put("departamentoId", u.getDepartamentoId());
            row.put("activo", u.isActivo());
            return row;
        }).toList();
    }

    public List<Map<String, Object>> getDimClientes(String tenantId, boolean includeFullPii) {
        return clienteRepo.findByTenantId(tenantId).stream().map(c -> {
            String fullName = ((c.getNombre() != null ? c.getNombre() : "") + " " +
                    (c.getApellido() != null ? c.getApellido() : "")).trim();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("clienteKey", c.getId());
            row.put("nombreCompleto", fullName);
            row.put("ci", includeFullPii ? c.getCi() : maskValue(c.getCi()));
            row.put("correo", includeFullPii ? c.getCorreo() : maskEmail(c.getCorreo()));
            row.put("tenantId", c.getTenantId());
            return row;
        }).toList();
    }

    public List<Map<String, Object>> getDimCalendario(LocalDate from, LocalDate to) {
        LocalDate end = to != null ? to : LocalDate.now(ZoneOffset.UTC);
        LocalDate start = from != null ? from : end.minusDays(1095);
        if (start.isAfter(end)) {
            LocalDate tmp = start;
            start = end;
            end = tmp;
        }
        if (Duration.between(start.atStartOfDay(), end.atStartOfDay()).toDays() > 1825) {
            start = end.minusDays(1825);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        WeekFields wf = WeekFields.ISO;
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            int month = d.getMonthValue();
            int quarter = ((month - 1) / 3) + 1;
            DayOfWeek dow = d.getDayOfWeek();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("fechaKey", d.format(KEY_FMT));
            row.put("fecha", d.format(DATE_FMT));
            row.put("anio", d.getYear());
            row.put("trimestre", "Q" + quarter);
            row.put("mes", month);
            row.put("nombreMes", d.getMonth().name());
            row.put("semanaAnio", d.get(wf.weekOfWeekBasedYear()));
            row.put("diaMes", d.getDayOfMonth());
            row.put("diaSemana", dow.name());
            row.put("esFinDeSemana", dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY);
            rows.add(row);
        }
        return rows;
    }

    // ── Executive KPI Summary ────────────────────────────────────────

    public Map<String, Object> getKpisSummary(
            String tenantId, Instant from, Instant to, String politicaId, String prioridad) {

        List<Map<String, Object>> tramites = getFactTramites(tenantId, from, to, politicaId, null, prioridad);
        List<Map<String, Object>> actividades = getFactActividades(tenantId, from, to, politicaId, null, null);
        Map<String, String> deptoNames = departamentoRepo.findByTenantId(tenantId).stream()
                .collect(Collectors.toMap(Departamento::getId, Departamento::getNombre, (a, b) -> a));

        long totalTramites = tramites.size();
        long completados = tramites.stream().filter(r -> "COMPLETADO".equals(r.get("estado"))).count();
        long enProgreso = tramites.stream().filter(r -> "EN_PROGRESO".equals(r.get("estado")) || "INICIADO".equals(r.get("estado"))).count();
        long cancelados = tramites.stream().filter(r -> "CANCELADO".equals(r.get("estado"))).count();
        long slaBreachedCount = tramites.stream().filter(r -> Boolean.TRUE.equals(r.get("slaBreached"))).count();
        double slaCompliancePct = totalTramites > 0 ? round2(((totalTramites - slaBreachedCount) * 100.0) / totalTramites) : 100.0;
        double avgCycleHours = round2(tramites.stream()
                .mapToDouble(r -> ((Number) r.getOrDefault("duracionHoras", 0.0)).doubleValue())
                .average().orElse(0.0));
        double totalCostBob = round2(tramites.stream()
                .mapToDouble(r -> ((Number) r.getOrDefault("costoTotalBob", 0.0)).doubleValue())
                .sum());

        long backlogActividades = actividades.stream()
                .filter(a -> "PENDIENTE".equals(a.get("estado")) || "EN_PROGRESO".equals(a.get("estado")))
                .count();
        double avgWaitMin = round2(actividades.stream()
                .mapToLong(a -> ((Number) a.getOrDefault("tiempoEsperaSegundos", 0L)).longValue())
                .average().orElse(0.0) / 60.0);

        Map<String, Long> byPoliticaMap = tramites.stream()
                .collect(Collectors.groupingBy(r -> String.valueOf(r.getOrDefault("politicaNombre", "N/A")), Collectors.counting()));
        List<Map<String, Object>> byPolitica = byPoliticaMap.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(e -> Map.<String, Object>of("nombre", e.getKey(), "total", e.getValue()))
                .toList();

        Map<String, Long> byDeptoMap = actividades.stream()
                .collect(Collectors.groupingBy(r -> {
                    Object dId = r.get("departamentoId");
                    return dId != null ? deptoNames.getOrDefault(dId.toString(), dId.toString()) : "General";
                }, Collectors.counting()));
        List<Map<String, Object>> byDepartamento = byDeptoMap.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(e -> Map.<String, Object>of("departamento", e.getKey(), "total", e.getValue()))
                .toList();

        Map<String, Long> byPrioridad = tramites.stream()
                .collect(Collectors.groupingBy(r -> String.valueOf(r.getOrDefault("prioridad", "NORMAL")), Collectors.counting()));

        Map<String, Long> dailyThroughputMap = new TreeMap<>();
        for (Map<String, Object> t : tramites) {
            String fk = t.get("fechaKey") != null ? t.get("fechaKey").toString() : null;
            if (fk != null && !fk.isBlank()) {
                dailyThroughputMap.merge(fk, 1L, Long::sum);
            }
        }
        List<Map<String, Object>> throughputDaily = dailyThroughputMap.entrySet().stream()
                .map(e -> Map.<String, Object>of("fechaKey", e.getKey(), "count", e.getValue()))
                .toList();

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("tenantId", tenantId);
        res.put("totalTramites", totalTramites);
        res.put("completados", completados);
        res.put("enProgreso", enProgreso);
        res.put("cancelados", cancelados);
        res.put("backlogActividades", backlogActividades);
        res.put("slaCompliancePct", slaCompliancePct);
        res.put("slaBreachCount", slaBreachedCount);
        res.put("avgCycleTimeHours", avgCycleHours);
        res.put("avgWaitTimeMinutes", avgWaitMin);
        res.put("totalLaborCostBob", totalCostBob);
        res.put("byPolitica", byPolitica);
        res.put("byDepartamento", byDepartamento);
        res.put("byPrioridad", byPrioridad);
        res.put("throughputDaily", throughputDaily);
        return res;
    }

    // ── BI API Keys & Power BI Config ────────────────────────────────

    public Map<String, Object> createApiKey(String tenantId, String nombre, Integer expiresDays, String createdBy) {
        if (nombre == null || nombre.isBlank()) {
            throw new BusinessRuleException("El nombre de la BI API Key es obligatorio.");
        }
        byte[] randomBytes = new byte[24];
        SECURE_RANDOM.nextBytes(randomBytes);
        String plaintext = "sfbi_" + Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        String hash = FileMediaUtils.sha256Hex(plaintext.getBytes(StandardCharsets.UTF_8));
        String prefix = plaintext.substring(0, Math.min(12, plaintext.length()));

        Instant now = Instant.now();
        Instant expira = (expiresDays != null && expiresDays > 0)
                ? now.plus(Duration.ofDays(Math.min(expiresDays, 3650)))
                : now.plus(Duration.ofDays(365));

        BiApiKey saved = biApiKeyRepo.save(BiApiKey.builder()
                .id(UUID.randomUUID().toString())
                .tenantId(tenantId)
                .nombre(nombre.trim())
                .keyHash(hash)
                .keyPrefix(prefix)
                .scopes(List.of("BI_READ"))
                .activo(true)
                .creadoPor(createdBy)
                .creadoEn(now)
                .expiraEn(expira)
                .build());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", saved.getId());
        out.put("nombre", saved.getNombre());
        out.put("keyPrefix", saved.getKeyPrefix());
        out.put("plaintextKey", plaintext);
        out.put("creadoEn", saved.getCreadoEn().toString());
        out.put("expiraEn", saved.getExpiraEn() != null ? saved.getExpiraEn().toString() : null);
        return out;
    }

    public List<Map<String, Object>> listApiKeys(String tenantId) {
        return biApiKeyRepo.findByTenantId(tenantId).stream().map(k -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", k.getId());
            m.put("nombre", k.getNombre());
            m.put("keyPrefix", k.getKeyPrefix());
            m.put("scopes", k.getScopes());
            m.put("activo", k.isActivo());
            m.put("creadoPor", k.getCreadoPor());
            m.put("creadoEn", k.getCreadoEn() != null ? k.getCreadoEn().toString() : null);
            m.put("expiraEn", k.getExpiraEn() != null ? k.getExpiraEn().toString() : null);
            m.put("ultimoUsoEn", k.getUltimoUsoEn() != null ? k.getUltimoUsoEn().toString() : null);
            return m;
        }).toList();
    }

    public void revokeApiKey(String id, String tenantId) {
        BiApiKey key = biApiKeyRepo.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("BiApiKey", "id", id));
        if (!Objects.equals(key.getTenantId(), tenantId)) {
            throw new AccessDeniedException("No puede revocar API Keys de otro tenant.");
        }
        key.setActivo(false);
        biApiKeyRepo.save(key);
    }

    public BiWorkspaceConfig getPowerBiConfig(String tenantId) {
        return biWorkspaceConfigRepo.findByTenantId(tenantId)
                .orElse(BiWorkspaceConfig.builder().tenantId(tenantId).autoRefreshMinutes(15).build());
    }

    public BiWorkspaceConfig savePowerBiConfig(
            String tenantId, String embedUrl, String reportName, String workspaceName, Integer autoRefreshMinutes, String updatedBy) {
        String cleanUrl = embedUrl != null ? embedUrl.trim() : "";
        if (!cleanUrl.isEmpty()
                && !cleanUrl.startsWith("https://app.powerbi.com/")
                && !cleanUrl.startsWith("https://app.fabric.microsoft.com/")) {
            throw new BusinessRuleException("La URL de Power BI Embed debe iniciar con https://app.powerbi.com/ o https://app.fabric.microsoft.com/.");
        }
        BiWorkspaceConfig cfg = biWorkspaceConfigRepo.findByTenantId(tenantId)
                .orElse(BiWorkspaceConfig.builder().id(UUID.randomUUID().toString()).tenantId(tenantId).build());
        cfg.setEmbedUrl(cleanUrl);
        cfg.setReportName(reportName != null ? reportName.trim() : "SmartFlow Executive BI");
        cfg.setWorkspaceName(workspaceName != null ? workspaceName.trim() : "SmartFlow Workspace");
        cfg.setAutoRefreshMinutes(autoRefreshMinutes != null ? Math.max(5, Math.min(autoRefreshMinutes, 1440)) : 15);
        cfg.setActualizadoPor(updatedBy);
        cfg.setActualizadoEn(Instant.now());
        return biWorkspaceConfigRepo.save(cfg);
    }

    // ── Power BI Desktop Starter Kit ZIP ─────────────────────────────

    public byte[] generatePowerBiStarterKitZip(String apiBaseUrl, String tenantId) {
        String cleanBase = (apiBaseUrl != null && !apiBaseUrl.isBlank())
                ? apiBaseUrl.replaceAll("/+$", "")
                : "http://localhost:8080";
        String biBase = cleanBase + "/api/bi/v1";

        String pqScript = """
                // SmartFlow BPM - Conector Power Query M (Esquema Estrella Multi-Tenant)
                // 1. Reemplace "PEGA_AQUI_TU_X_BI_API_KEY" por su BI API Key generada en Power BI Studio.
                // 2. Usa Web.Contents(..., [RelativePath=..., Query=...]) + List.Generate para compatibilidad
                //    con actualización programada en Power BI Service y paginación > 5000 filas.
                // 3. Cargue todas las tablas en Power BI Desktop y cree relaciones por:
                //    - fact_tramites[politicaId] -> dim_politicas[politicaKey]
                //    - fact_actividades[tramiteId] -> fact_tramites[tramiteId]
                //    - fact_actividades[departamentoId] -> dim_departamentos[departamentoKey]
                //    - fact_actividades[fechaKey] -> dim_calendario[fechaKey]
                let
                    BaseUrl = "%s",
                    ApiKey = "PEGA_AQUI_TU_X_BI_API_KEY",
                    PageSize = 5000,
                    FetchPage = (endpoint as text, pageIndex as number) as list =>
                        let
                            CleanPath = if Text.StartsWith(endpoint, "/") then Text.RemoveRange(endpoint, 0, 1) else endpoint,
                            Response = Json.Document(Web.Contents(BaseUrl, [
                                RelativePath = CleanPath,
                                Query = [page = Text.From(pageIndex), size = Text.From(PageSize)],
                                Headers = [#"X-BI-Api-Key" = ApiKey, #"Accept" = "application/json"]
                            ]))
                        in
                            if Response is list then Response else {},
                    FetchTable = (endpoint as text) as table =>
                        let
                            Pages = List.Generate(
                                () => [Page = 0, Items = FetchPage(endpoint, 0)],
                                each List.Count([Items]) > 0,
                                each [Page = [Page] + 1, Items = if List.Count([Items]) = PageSize then FetchPage(endpoint, [Page] + 1) else {}],
                                each [Items]
                            ),
                            AllItems = List.Combine(Pages),
                            ToTable = Table.FromList(AllItems, Splitter.SplitByNothing(), null, null, ExtraValues.Error),
                            Expanded = if Table.IsEmpty(ToTable) then #table({}, {}) else Table.ExpandRecordColumn(ToTable, "Column1", Record.FieldNames(ToTable{0}[Column1]))
                        in
                            Expanded,
                    FactTramitesRaw = FetchTable("/fact/tramites"),
                    FactTramites = if Table.IsEmpty(FactTramitesRaw) then FactTramitesRaw else Table.TransformColumnTypes(FactTramitesRaw, {
                        {"duracionHoras", type number},
                        {"costoTotalBob", type number},
                        {"totalActividades", Int64.Type},
                        {"actividadesCompletadas", Int64.Type},
                        {"slaBreached", type logical}
                    }),
                    FactActividadesRaw = FetchTable("/fact/actividades"),
                    FactActividades = if Table.IsEmpty(FactActividadesRaw) then FactActividadesRaw else Table.TransformColumnTypes(FactActividadesRaw, {
                        {"duracionSegundos", Int64.Type},
                        {"tiempoEsperaSegundos", type number},
                        {"slaMinutosSnapshot", Int64.Type},
                        {"cumpleSla", type logical},
                        {"slaBreached", type logical},
                        {"costoHoraSnapshotBs", type number},
                        {"costoTotalBs", type number},
                        {"fallbackEjecutado", type logical}
                    }),
                    DimPoliticas = FetchTable("/dim/politicas"),
                    DimDepartamentos = FetchTable("/dim/departamentos"),
                    DimUsuarios = FetchTable("/dim/usuarios"),
                    DimClientes = FetchTable("/dim/clientes"),
                    DimCalendario = FetchTable("/dim/calendario")
                in
                    [
                        fact_tramites = FactTramites,
                        fact_actividades = FactActividades,
                        dim_politicas = DimPoliticas,
                        dim_departamentos = DimDepartamentos,
                        dim_usuarios = DimUsuarios,
                        dim_clientes = DimClientes,
                        dim_calendario = DimCalendario
                    ]
                """.formatted(biBase);

        String pbidsJson = """
                {
                  "version": "0.1",
                  "connections": [
                    {
                      "details": {
                        "protocol": "http",
                        "address": {
                          "url": "%s/fact/tramites?format=json&size=5000"
                        }
                      },
                      "options": {},
                      "mode": "Import"
                    }
                  ]
                }
                """.formatted(biBase);

        String daxMeasures = """
                // Medidas DAX Recomendadas para SmartFlow BPM
                Total Tramites = COUNTROWS('fact_tramites')
                Tramites Completados = CALCULATE(COUNTROWS('fact_tramites'), 'fact_tramites'[estado] = "COMPLETADO")
                Backlog Activo = CALCULATE(COUNTROWS('fact_tramites'), 'fact_tramites'[estado] IN {"INICIADO", "EN_PROGRESO"})
                SLA Compliance % =
                    DIVIDE(
                        CALCULATE(COUNTROWS('fact_tramites'), 'fact_tramites'[slaBreached] = FALSE()),
                        COUNTROWS('fact_tramites'),
                        1
                    )
                Avg Cycle Time (Hours) = AVERAGE('fact_tramites'[duracionHoras])
                Total Labor Cost (BOB) = SUM('fact_actividades'[costoTotalBs])
                Avg Wait Time (Min) = DIVIDE(AVERAGE('fact_actividades'[tiempoEsperaSegundos]), 60, 0)
                Fallback AI/Webhook % =
                    DIVIDE(
                        CALCULATE(COUNTROWS('fact_actividades'), 'fact_actividades'[fallbackEjecutado] = TRUE()),
                        COUNTROWS('fact_actividades'),
                        0
                    )
                """;

        String readme = """
                # SmartFlow BPM - Power BI Starter Kit (Tenant: %s)

                ## Contenido del Paquete
                - `SmartFlow_BI_Connector.pq`: Script Power Query M recomendado (gestiona la autenticación por header `X-BI-Api-Key`, paginación automática y tipado de columnas para Power BI Service).
                - `SmartFlow_BI.pbids`: Archivo de referencia para inspección rápida de la URL base en Power BI Desktop (no incluye el header `X-BI-Api-Key`, por lo que para actualizar datos debes usar `SmartFlow_BI_Connector.pq`).
                - `DAX_Measures.dax`: Catálogo de medidas DAX listas para tus tableros ejecutivos.

                ## Pasos Rápidos en Power BI Desktop
                1. En **Power BI Studio** dentro de SmartFlow (`/analytics`), genera una **BI API Key** y cópiala.
                2. Abre **Power BI Desktop** -> *Obtener datos* -> *Consulta en blanco* -> *Editor avanzado*.
                3. Pega el contenido de `SmartFlow_BI_Connector.pq` y reemplaza `PEGA_AQUI_TU_X_BI_API_KEY`.
                4. Navega cada tabla (`fact_tramites`, `fact_actividades`, `dim_*`) y cierra & aplica.
                5. Crea las medidas de `DAX_Measures.dax` y publica en tu workspace de Power BI Service / Microsoft Fabric.
                6. Copia la URL de Embed (`https://app.powerbi.com/...`) en **Power BI Studio** para incrustar el tablero dentro de SmartFlow.
                """.formatted(tenantId);

        try (ByteArrayOutputStream baos = new ByteArrayOutputStream(); ZipOutputStream zos = new ZipOutputStream(baos)) {
            writeZipEntry(zos, "SmartFlow_BI_Connector.pq", pqScript);
            writeZipEntry(zos, "SmartFlow_BI.pbids", pbidsJson);
            writeZipEntry(zos, "DAX_Measures.dax", daxMeasures);
            writeZipEntry(zos, "README_PowerBI_Setup.md", readme);
            zos.finish();
            return baos.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("No se pudo empaquetar el Starter Kit de Power BI: " + e.getMessage(), e);
        }
    }

    private void writeZipEntry(ZipOutputStream zos, String name, String content) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    // ── CSV Export & Helpers ─────────────────────────────────────────

    public String toCsv(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return "";
        }
        List<String> headers = new ArrayList<>(rows.get(0).keySet());
        StringBuilder sb = new StringBuilder();
        sb.append(headers.stream().map(this::escapeCsv).collect(Collectors.joining(","))).append("\r\n");
        for (Map<String, Object> row : rows) {
            List<String> cells = new ArrayList<>(headers.size());
            for (String h : headers) {
                Object val = row.get(h);
                cells.add(escapeCsv(val != null ? String.valueOf(val) : ""));
            }
            sb.append(String.join(",", cells)).append("\r\n");
        }
        return sb.toString();
    }

    private String escapeCsv(String raw) {
        if (raw == null) return "\"\"";
        boolean needsQuotes = raw.contains(",") || raw.contains("\"") || raw.contains("\n") || raw.contains("\r");
        String escaped = raw.replace("\"", "\"\"");
        return needsQuotes ? "\"" + escaped + "\"" : escaped;
    }

    private long resolveDuracionSegundos(RegistroActividad r) {
        if (r.getDuracionSegundos() != null) return r.getDuracionSegundos();
        Instant start = r.getTomadoEn() != null ? r.getTomadoEn() : r.getAsignadoEn();
        Instant end = r.getCompletadoEn();
        return (start != null && end != null) ? Math.max(0L, Duration.between(start, end).getSeconds()) : 0L;
    }

    private long resolveEsperaSegundos(RegistroActividad r) {
        if (r.getTiempoEsperaSegundos() != null) return r.getTiempoEsperaSegundos();
        if (r.getAsignadoEn() != null && r.getTomadoEn() != null) {
            return Math.max(0L, Duration.between(r.getAsignadoEn(), r.getTomadoEn()).getSeconds());
        }
        return 0L;
    }

    private double computeCostoRegistroBob(RegistroActividad r) {
        long seg = resolveDuracionSegundos(r);
        double rate = r.getCostoHoraSnapshotBs() != null ? r.getCostoHoraSnapshotBs() : 55.0;
        return (seg / 3600.0) * rate;
    }

    private String toDateKey(Instant instant) {
        if (instant == null) return null;
        return LocalDate.ofInstant(instant, ZoneOffset.UTC).format(KEY_FMT);
    }

    private String maskValue(String val) {
        if (val == null || val.length() <= 3) return "***";
        return "***" + val.substring(val.length() - 3);
    }

    private String maskEmail(String email) {
        if (email == null || !email.contains("@")) return "***";
        String[] parts = email.split("@", 2);
        String prefix = parts[0].length() <= 2 ? "*" : parts[0].substring(0, 2) + "***";
        return prefix + "@" + parts[1];
    }

    private double round2(double val) {
        return Math.round(val * 100.0) / 100.0;
    }
}
