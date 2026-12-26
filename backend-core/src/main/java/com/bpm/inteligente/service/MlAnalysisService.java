package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.Actividad;
import com.bpm.inteligente.domain.Cargo;
import com.bpm.inteligente.domain.PoliticaNegocio;
import com.bpm.inteligente.domain.RegistroActividad;
import com.bpm.inteligente.domain.Tramite;
import com.bpm.inteligente.domain.Transicion;
import com.bpm.inteligente.domain.enums.EstadoRegistro;
import com.bpm.inteligente.domain.enums.TipoActividad;
import com.bpm.inteligente.dto.AnalysisResultDTO;
import com.bpm.inteligente.dto.DomainMapper;
import com.bpm.inteligente.dto.FlowPulseMetricsDTO;
import com.bpm.inteligente.dto.InsightsResultDTO;
import com.bpm.inteligente.dto.PoliticaDTO;
import com.bpm.inteligente.repository.CargoRepository;
import com.bpm.inteligente.repository.PoliticaNegocioRepository;
import com.bpm.inteligente.repository.RegistroActividadRepository;
import com.bpm.inteligente.repository.TramiteRepository;
import org.springframework.web.util.UriComponentsBuilder;
import com.bpm.inteligente.config.TenantContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Servicio de Análisis ML y Simulación de Procesos BPM.
 * 
 * ARQUITECTURA (Fase 1 — Desacoplamiento):
 * - analyze(PoliticaDTO) → SE QUEDA EN JAVA (análisis estático de grafos, no
 * requiere ML)
 * - analyzeRealData(politicaId) → SE DELEGA A PYTHON (análisis de datos
 * históricos, futuro Scikit-learn)
 * - simulate(PoliticaDTO, n) → SE QUEDA EN JAVA (simulación Monte Carlo, no
 * requiere ML)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MlAnalysisService {

    private final RegistroActividadRepository registroRepo;
    private final ObjectMapper objectMapper;
    private final PoliticaNegocioRepository politicaRepo;
    private final TramiteRepository tramiteRepo;
    private final CargoRepository cargoRepo;

    /** URL base del microservicio Python */
    @Value("${ai.microservice.url:http://localhost:8000}")
    private String aiMicroserviceUrl;

    /** Secreto para autenticación inter-servicios */
    @Value("${ai.microservice.secret:dev_secret_local_only}")
    private String aiApiSecret;

    @Autowired(required = false)
    @Qualifier("aiRestTemplate")
    private RestTemplate aiRestTemplate;

    private RestTemplate restTemplate = new RestTemplate();

    private RestTemplate client() {
        return aiRestTemplate != null ? aiRestTemplate : restTemplate;
    }

    /**
     * Análisis basado en datos REALES de ejecución histórica.
     * DELEGADO AL MICROSERVICIO PYTHON (Fase 3).
     * Ya no envía todos los registros, solo envía el politicaId para que Python lea
     * de DB.
     */
    public AnalysisResultDTO analyzeRealData(String politicaId) {
        try {
            String url = aiMicroserviceUrl + "/api/ai/analyze-bottlenecks";
            log.info("Delegando análisis ML al microservicio Python: {}", url);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-API-Secret", aiApiSecret);

            Map<String, Object> payload = new HashMap<>();
            payload.put("politicaId", politicaId);
            payload.put("registrosCompletados", new ArrayList<>()); // Vacío, Python lee directo de MongoDB
            payload.put("tenantId", TenantContext.getCurrentTenant());

            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(payload, headers);
            ResponseEntity<AnalysisResultDTO> response = client().postForEntity(url, entity,
                    AnalysisResultDTO.class);

            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                log.info("Respuesta exitosa del análisis ML Python");
                return response.getBody();
            }

            log.warn("Microservicio Python respondió con status {}, usando fallback Java", response.getStatusCode());
            return analyzeRealDataFallback(null);

        } catch (Exception e) {
            log.warn("Microservicio Python no disponible para ML ({}), usando fallback Java", e.getMessage());
            return analyzeRealDataFallback(null);
        }
    }

    /**
     * Obtiene insights completos generados por ML y Groq.
     * Llama al nuevo endpoint de Fase 3 en Python.
     */
    public InsightsResultDTO obtenerInsights(String politicaId) {
        try {
            @SuppressWarnings("deprecation")
            UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(aiMicroserviceUrl + "/api/ai/insights");
            if (politicaId != null && !politicaId.isEmpty() && !politicaId.equals("null")) {
                builder.queryParam("politicaId", politicaId);
            }
            String tid = TenantContext.getCurrentTenant();
            if (tid != null && !tid.isEmpty()) {
                builder.queryParam("tenantId", tid);
            }

            String url = builder.toUriString();
            log.info("Obteniendo Insights ML desde Python: {}", url);

            HttpHeaders headers = new HttpHeaders();
            headers.set("X-API-Secret", aiApiSecret);
            HttpEntity<Void> entity = new HttpEntity<>(headers);

            ResponseEntity<InsightsResultDTO> response = client().exchange(
                    url,
                    org.springframework.http.HttpMethod.GET,
                    entity,
                    InsightsResultDTO.class);

            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return response.getBody();
            }

            throw new RuntimeException("Error del servidor Python: " + response.getStatusCode());

        } catch (Exception e) {
            log.error("No se pudieron obtener insights: {}", e.getMessage());
            // Retorna un objeto vacío con mensaje de error
            return InsightsResultDTO.builder()
                    .politicaId(politicaId)
                    .insightsNaturales("Error al contactar el motor de ML: " + e.getMessage())
                    .build();
        }
    }

    /**
     * Obtiene métricas ejecutivas reales del Dashboard Analítico desde el
     * microservicio Python, propagando filtros y umbral SLA configurable.
     */
    public FlowPulseMetricsDTO obtenerFlowPulseMetrics(String politicaId, Double slaHorasMeta, String cluster) {
        try {
            @SuppressWarnings("deprecation")
            UriComponentsBuilder builder = UriComponentsBuilder
                    .fromHttpUrl(aiMicroserviceUrl + "/api/ai/flowpulse/summary");
            if (politicaId != null && !politicaId.isEmpty() && !politicaId.equals("null")) {
                builder.queryParam("politicaId", politicaId);
            }
            if (slaHorasMeta != null && slaHorasMeta > 0) {
                builder.queryParam("slaHorasMeta", slaHorasMeta);
            }
            if (cluster != null && !cluster.isEmpty() && !cluster.equals("all")) {
                builder.queryParam("cluster", cluster);
            }
            String tid = TenantContext.getCurrentTenant();
            if (tid != null && !tid.isEmpty()) {
                builder.queryParam("tenantId", tid);
            }

            String url = builder.toUriString();
            log.info("Obteniendo métricas FlowPulse desde Python: {}", url);

            HttpHeaders headers = new HttpHeaders();
            headers.set("X-API-Secret", aiApiSecret);
            HttpEntity<Void> entity = new HttpEntity<>(headers);

            ResponseEntity<FlowPulseMetricsDTO> response = client().exchange(
                    url,
                    org.springframework.http.HttpMethod.GET,
                    entity,
                    FlowPulseMetricsDTO.class);

            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return response.getBody();
            }

            throw new RuntimeException("Error del servidor Python: " + response.getStatusCode());

        } catch (Exception e) {
            log.error("No se pudieron obtener métricas FlowPulse: {}", e.getMessage());
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "No se pudieron calcular métricas reales desde el servicio analítico: " + e.getMessage());
        }
    }

    /**
     * Fallback local para análisis de datos reales.
     * Usa la lógica original de Java cuando Python no está disponible.
     */
    private AnalysisResultDTO analyzeRealDataFallback(List<RegistroActividad> completados) {
        List<AnalysisResultDTO.Finding> findings = new ArrayList<>();

        if (completados == null) {
            String tid = TenantContext.getCurrentTenant();
            List<RegistroActividad> base = (tid != null && !tid.isBlank())
                    ? registroRepo.findByTenantIdAndEstado(tid, EstadoRegistro.HECHO)
                    : registroRepo.findByEstadoIn(List.of(EstadoRegistro.HECHO));
            completados = base.stream()
                    .filter(r -> r.getAsignadoEn() != null && r.getCompletadoEn() != null)
                    .collect(Collectors.toList());
        }

        if (completados.isEmpty()) {
            findings.add(AnalysisResultDTO.Finding.builder()
                    .type("INFO").severity("INFO").nodeId("")
                    .message(
                            "No hay suficientes datos históricos para análisis. Complete más tareas para obtener insights.")
                    .suggestion("Ejecute al menos 5 trámites completos para obtener estadísticas significativas.")
                    .build());
            return AnalysisResultDTO.builder().findings(findings).build();
        }

        // Agrupar por actividad y calcular tiempos promedio en minutos
        Map<String, List<Long>> tiemposPorActividad = new HashMap<>();
        for (RegistroActividad r : completados) {
            long duracionMinutos = Duration.between(r.getAsignadoEn(), r.getCompletadoEn()).toMinutes();
            if (duracionMinutos < 0)
                duracionMinutos = 0;
            tiemposPorActividad.computeIfAbsent(r.getActividadId(), k -> new ArrayList<>()).add(duracionMinutos);
        }

        double promedioGlobal = completados.stream()
                .mapToLong(r -> Duration.between(r.getAsignadoEn(), r.getCompletadoEn()).toMinutes())
                .average().orElse(0);

        for (Map.Entry<String, List<Long>> entry : tiemposPorActividad.entrySet()) {
            double promedio = entry.getValue().stream().mapToLong(v -> v != null ? v : 0L).average().orElse(0);
            int count = entry.getValue().size();

            if (promedio > promedioGlobal * 2 && count >= 2) {
                findings.add(AnalysisResultDTO.Finding.builder()
                        .type("BOTTLENECK_REAL").severity("CRITICAL").nodeId(entry.getKey())
                        .message(String.format(
                                "Cuello de botella: Actividad '%s' toma %.0f min en promedio (%.0f min global, %d ejecuciones).",
                                entry.getKey(), promedio, promedioGlobal, count))
                        .suggestion(
                                "Considere dividir esta tarea, asignar más personal, o automatizar pasos repetitivos.")
                        .build());
            } else if (promedio > promedioGlobal * 1.5 && count >= 2) {
                findings.add(AnalysisResultDTO.Finding.builder()
                        .type("SLOW_ACTIVITY").severity("WARNING").nodeId(entry.getKey())
                        .message(String.format(
                                "Actividad '%s' más lenta que el promedio: %.0f min vs %.0f min global (%d ejecuciones).",
                                entry.getKey(), promedio, promedioGlobal, count))
                        .suggestion("Revise si hay pasos innecesarios o formularios demasiado complejos.")
                        .build());
            }
        }

        if (findings.isEmpty()) {
            findings.add(AnalysisResultDTO.Finding.builder()
                    .type("OK").severity("INFO").nodeId("")
                    .message(String.format(
                            "Proceso opera dentro de parámetros normales. Promedio: %.0f min/tarea (%d tareas).",
                            promedioGlobal, completados.size()))
                    .suggestion("Continúe monitoreando. Los datos mejorarán con más ejecuciones.")
                    .build());
        }

        return AnalysisResultDTO.builder().findings(findings).build();
    }

    /**
     * Análisis ESTRUCTURAL del grafo BPM.
     * SE QUEDA EN JAVA — No requiere ML, es lógica pura de grafos.
     */
    public AnalysisResultDTO analyze(PoliticaDTO politica) {
        List<AnalysisResultDTO.Finding> findings = new ArrayList<>();

        if (politica == null || politica.getCalles() == null || politica.getTransiciones() == null) {
            return AnalysisResultDTO.builder().findings(findings).build();
        }

        Map<String, Actividad> nodeMap = new HashMap<>();
        politica.getCalles().forEach(c -> c.getActividades().forEach(a -> nodeMap.put(a.getId(), a)));

        Map<String, List<String>> adjList = new HashMap<>();
        Map<String, List<String>> reverseAdjList = new HashMap<>();
        Map<String, Integer> inDegree = new HashMap<>();
        Map<String, Integer> outDegree = new HashMap<>();

        nodeMap.keySet().forEach(id -> {
            adjList.put(id, new ArrayList<>());
            reverseAdjList.put(id, new ArrayList<>());
            inDegree.put(id, 0);
            outDegree.put(id, 0);
        });

        for (Transicion t : politica.getTransiciones()) {
            if (nodeMap.containsKey(t.getOrigenId()) && nodeMap.containsKey(t.getDestinoId())) {
                adjList.get(t.getOrigenId()).add(t.getDestinoId());
                reverseAdjList.get(t.getDestinoId()).add(t.getOrigenId());
                outDegree.put(t.getOrigenId(), outDegree.get(t.getOrigenId()) + 1);
                inDegree.put(t.getDestinoId(), inDegree.get(t.getDestinoId()) + 1);
            }
        }

        // 1. Detectar Nodos Huérfanos
        nodeMap.forEach((id, act) -> {
            if (inDegree.get(id) == 0 && outDegree.get(id) == 0) {
                findings.add(AnalysisResultDTO.Finding.builder()
                        .type("ORPHAN").severity("WARNING").nodeId(id)
                        .message("El nodo '" + act.getNombre() + "' no está conectado a nada.")
                        .suggestion("Conecta este nodo al flujo o elimínalo si ya no es necesario.")
                        .build());
            }
        });

        // 2. Detectar Dead-ends
        nodeMap.forEach((id, act) -> {
            if (outDegree.get(id) == 0 && !act.isEsFinal() && inDegree.get(id) > 0) {
                findings.add(AnalysisResultDTO.Finding.builder()
                        .type("DEAD_END").severity("CRITICAL").nodeId(id)
                        .message("El nodo '" + act.getNombre()
                                + "' recibe flujo pero no tiene salidas ni está marcado como Fin.")
                        .suggestion("Añade una conexión de salida o marca el nodo como Punto de Finalización.")
                        .build());
            }
        });

        // 3. Detectar Nodos Iniciales sin salidas
        nodeMap.forEach((id, act) -> {
            if (act.isEsInicial() && outDegree.get(id) == 0) {
                findings.add(AnalysisResultDTO.Finding.builder()
                        .type("INVALID_BPMN").severity("CRITICAL").nodeId(id)
                        .message("El nodo de inicio '" + act.getNombre() + "' no tiene conexiones de salida.")
                        .suggestion("El flujo debe empezar conectando el nodo inicial a la primera actividad.")
                        .build());
            }
        });

        // 4. Detectar Caminos Inalcanzables
        nodeMap.forEach((id, act) -> {
            if (!act.isEsInicial() && inDegree.get(id) == 0 && outDegree.get(id) > 0) {
                findings.add(AnalysisResultDTO.Finding.builder()
                        .type("UNREACHABLE").severity("WARNING").nodeId(id)
                        .message("El nodo '" + act.getNombre() + "' tiene salidas pero no recibe entradas.")
                        .suggestion("Conecta un nodo previo a esta actividad o márcala como Inicio.")
                        .build());
            }
        });

        // 5. Detectar Cuellos de Botella Estructurales
        nodeMap.forEach((id, act) -> {
            if (inDegree.get(id) >= 3 && !act.getTipo().name().equals("JOIN")) {
                findings.add(AnalysisResultDTO.Finding.builder()
                        .type("BOTTLENECK").severity("WARNING").nodeId(id)
                        .message("La actividad '" + act.getNombre()
                                + "' recibe 3 o más flujos, lo que puede causar embotellamientos.")
                        .suggestion(
                                "Considera dividir la tarea, delegar a otra calle o utilizar una compuerta de sincronización (Join).")
                        .build());
            }
        });

        // 6. Detectar Ciclos Infinitos
        Set<String> visited = new HashSet<>();
        Set<String> recursionStack = new HashSet<>();
        List<String> startNodes = nodeMap.values().stream()
                .filter(a -> a != null && a.isEsInicial())
                .map(a -> a.getId())
                .collect(Collectors.toList());

        for (String startNode : startNodes) {
            if (hasCycleAndDeadlock(startNode, adjList, visited, recursionStack, nodeMap)) {
                findings.add(AnalysisResultDTO.Finding.builder()
                        .type("INFINITE_LOOP").severity("CRITICAL").nodeId(startNode)
                        .message("Se detectó un posible bucle infinito o ciclo sin condición de salida clara.")
                        .suggestion(
                                "Revisa las compuertas de decisión en este camino para asegurar que haya una ruta hacia un fin.")
                        .build());
                break;
            }
        }

        return AnalysisResultDTO.builder().findings(findings).build();
    }

    private boolean hasCycleAndDeadlock(String current, Map<String, List<String>> adjList,
            Set<String> visited, Set<String> recursionStack, Map<String, Actividad> nodeMap) {
        if (recursionStack.contains(current))
            return true;
        if (visited.contains(current))
            return false;

        visited.add(current);
        recursionStack.add(current);

        for (String neighbor : adjList.get(current)) {
            if (hasCycleAndDeadlock(neighbor, adjList, visited, recursionStack, nodeMap))
                return true;
        }

        recursionStack.remove(current);
        return false;
    }

    /**
     * Simulación Monte Carlo de ejecución de procesos.
     * SE QUEDA EN JAVA — No requiere ML, es simulación probabilística.
     */
    public AnalysisResultDTO.SimulationResult simulate(PoliticaDTO politica, int instances) {
        int clampedInstances = Math.max(1, Math.min(instances > 0 ? instances : 1000, 5000));
        Map<String, Actividad> nodeMap = new HashMap<>();
        politica.getCalles().forEach(c -> c.getActividades().forEach(a -> nodeMap.put(a.getId(), a)));

        Map<String, List<String>> adjList = new HashMap<>();
        nodeMap.keySet().forEach(id -> adjList.put(id, new ArrayList<>()));
        for (Transicion t : politica.getTransiciones()) {
            if (nodeMap.containsKey(t.getOrigenId()) && nodeMap.containsKey(t.getDestinoId())) {
                adjList.get(t.getOrigenId()).add(t.getDestinoId());
            }
        }

        List<String> startNodes = nodeMap.values().stream()
                .filter(a -> a != null && a.isEsInicial())
                .map(a -> a.getId())
                .collect(Collectors.toList());

        if (startNodes.isEmpty()) {
            return AnalysisResultDTO.SimulationResult.builder().simulatedInstances(0).build();
        }

        Random rand = new Random();
        double totalTimeSum = 0;
        Map<String, Integer> visits = new HashMap<>();
        nodeMap.keySet().forEach(k -> visits.put(k, 0));
        int blocked = 0;

        for (int i = 0; i < clampedInstances; i++) {
            String curr = startNodes.get(rand.nextInt(startNodes.size()));
            double instanceTime = 0;
            int stepCount = 0;

            while (curr != null && stepCount < 1000) {
                visits.put(curr, visits.get(curr) + 1);
                Actividad a = nodeMap.get(curr);
                if (a.getTipo().name().startsWith("TAREA")) {
                    instanceTime += 5 + (rand.nextDouble() * 10);
                } else if (a.getTipo().name().equals("DECISION")) {
                    instanceTime += 1;
                }

                if (a.isEsFinal() || adjList.get(curr).isEmpty())
                    break;

                List<String> neighbors = adjList.get(curr);
                curr = neighbors.get(rand.nextInt(neighbors.size()));
                stepCount++;
            }

            if (stepCount >= 1000)
                blocked++;
            totalTimeSum += instanceTime;
        }

        Map<String, Double> avgNodeTime = new HashMap<>();
        nodeMap.keySet().forEach(k -> avgNodeTime.put(k, visits.get(k) > 0 ? 10.0 : 0.0));

        return AnalysisResultDTO.SimulationResult.builder()
                .simulatedInstances(clampedInstances)
                .averageTotalTimeMinutes(clampedInstances > 0 ? totalTimeSum / clampedInstances : 0)
                .bottleneckCounts(visits)
                .blockedInstances(blocked)
                .averageNodeTimeMinutes(avgNodeTime)
                .build();
    }

    /**
     * Simulador Gemelo Digital "What-If" (Antes vs. Después) con duraciones empíricas reales
     * y costos laborales reales en Bolivianos (Bs.) y Dólares (USD).
     */
    public AnalysisResultDTO.WhatIfComparisonResult simularWhatIf(
            PoliticaDTO politicaPropuesta,
            String politicaBaselineId,
            int instances) {
        int runs = Math.max(50, Math.min(instances > 0 ? instances : 500, 5000));
        String tenantId = TenantContext.getCurrentTenant();
        if ((tenantId == null || tenantId.isBlank()) && politicaPropuesta != null) {
            tenantId = politicaPropuesta.getTenantId();
        }

        double hourlyCostBob = calcularCostoHoraPromedioBob(tenantId);
        Map<String, Double> empiricalMinutes = cargarPromediosHistoricosPorActividad(tenantId);

        PoliticaDTO baselineDto = politicaPropuesta;
        if (politicaBaselineId != null && !politicaBaselineId.isBlank()) {
            Optional<PoliticaNegocio> baseOpt = politicaRepo.findById(politicaBaselineId);
            if (baseOpt.isPresent()) {
                baselineDto = DomainMapper.toDTO(baseOpt.get());
            }
        }

        SimulationMetricPair baseRes = ejecutarMonteCarloEmpirico(baselineDto, runs, empiricalMinutes, hourlyCostBob);
        SimulationMetricPair propRes = ejecutarMonteCarloEmpirico(politicaPropuesta, runs, empiricalMinutes, hourlyCostBob);

        double baseTime = baseRes.avgTime;
        double propTime = propRes.avgTime;
        double reductionPct = baseTime > 0 ? ((baseTime - propTime) / baseTime) * 100.0 : 0.0;
        double savingsBob = baseRes.avgCostBob - propRes.avgCostBob;
        double exchangeRate = 6.96;
        double baseUsd = baseRes.avgCostBob / exchangeRate;
        double propUsd = propRes.avgCostBob / exchangeRate;
        double savingsUsd = savingsBob / exchangeRate;

        String resumen = String.format(Locale.US,
                "Comparativa Digital Twin (%d casos): Tiempo %s en %.1f%% (%.1f -> %.1f min). Impacto financiero: %s Bs. %.2f ($%.2f USD) por trámite.",
                runs,
                reductionPct >= 0 ? "reducido" : "incrementado",
                Math.abs(reductionPct),
                baseTime,
                propTime,
                savingsBob >= 0 ? "ahorro de" : "costo adicional de",
                Math.abs(savingsBob),
                Math.abs(savingsUsd));

        return AnalysisResultDTO.WhatIfComparisonResult.builder()
                .simulatedInstances(runs)
                .baselineTimeMinutes(round2(baseTime))
                .proposedTimeMinutes(round2(propTime))
                .timeReductionPercent(round2(reductionPct))
                .baselineCostBob(round2(baseRes.avgCostBob))
                .proposedCostBob(round2(propRes.avgCostBob))
                .savingsBobPerCase(round2(savingsBob))
                .savingsUsdPerCase(round2(savingsUsd))
                .baselineCostUsd(round2(baseUsd))
                .proposedCostUsd(round2(propUsd))
                .resumenEjecutivo(resumen)
                .baselineNodeMinutes(baseRes.nodeAvgs)
                .proposedNodeMinutes(propRes.nodeAvgs)
                .build();
    }

    /**
     * Mapa de calor de Process Mining en vivo sobre las actividades y transiciones de una política.
     */
    public AnalysisResultDTO.HeatmapResult obtenerMapaCalor(String politicaId) {
        PoliticaNegocio politica = politicaRepo.findById(politicaId).orElse(null);
        if (politica == null || politica.getCalles() == null) {
            return AnalysisResultDTO.HeatmapResult.builder()
                    .politicaId(politicaId)
                    .nodes(List.of())
                    .transitionCounts(Map.of())
                    .build();
        }

        List<Tramite> tramites = tramiteRepo.findByPoliticaId(politicaId);
        List<String> tramiteIds = tramites.stream().map(Tramite::getId).toList();

        List<RegistroActividad> registros = tramiteIds.isEmpty()
                ? List.of()
                : registroRepo.findByTramiteIdIn(tramiteIds);

        Map<String, Integer> waitingByAct = new HashMap<>();
        Map<String, List<Double>> durationsByAct = new HashMap<>();
        for (RegistroActividad r : registros) {
            if (r.getEstado() == EstadoRegistro.PENDIENTE || r.getEstado() == EstadoRegistro.EN_PROGRESO) {
                waitingByAct.merge(r.getActividadId(), 1, Integer::sum);
            } else if (r.getEstado() == EstadoRegistro.HECHO && r.getAsignadoEn() != null && r.getCompletadoEn() != null) {
                double mins = Math.max(0.1, Duration.between(r.getAsignadoEn(), r.getCompletadoEn()).toSeconds() / 60.0);
                durationsByAct.computeIfAbsent(r.getActividadId(), k -> new ArrayList<>()).add(mins);
            }
        }

        double maxMetric = 1.0;
        List<Actividad> todas = politica.getCalles().stream()
                .filter(Objects::nonNull)
                .flatMap(c -> c.getActividades() != null ? c.getActividades().stream() : java.util.stream.Stream.empty())
                .filter(Objects::nonNull)
                .toList();

        for (Actividad a : todas) {
            int wait = waitingByAct.getOrDefault(a.getId(), 0);
            double avg = durationsByAct.getOrDefault(a.getId(), List.of()).stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
            maxMetric = Math.max(maxMetric, wait * 25.0 + avg);
        }

        List<AnalysisResultDTO.HeatmapNodeMetric> nodeMetrics = new ArrayList<>();
        for (Actividad a : todas) {
            int wait = waitingByAct.getOrDefault(a.getId(), 0);
            List<Double> durs = durationsByAct.getOrDefault(a.getId(), List.of());
            double avg = durs.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
            int score = (int) Math.min(100, Math.round(((wait * 25.0 + avg) / maxMetric) * 100.0));
            String level = score >= 75 ? "CRITICAL" : score >= 50 ? "HIGH" : score >= 25 ? "MEDIUM" : "LOW";
            nodeMetrics.add(AnalysisResultDTO.HeatmapNodeMetric.builder()
                    .nodeId(a.getId())
                    .nombre(a.getNombre())
                    .waitingCount(wait)
                    .completedCount(durs.size())
                    .avgMinutes(round2(avg))
                    .heatScore(score)
                    .level(level)
                    .build());
        }

        Map<String, Integer> transitionCounts = new HashMap<>();
        if (politica.getTransiciones() != null) {
            Set<String> ejecutadas = registros.stream().map(RegistroActividad::getActividadId).collect(Collectors.toSet());
            for (Transicion t : politica.getTransiciones()) {
                int freq = (ejecutadas.contains(t.getOrigenId()) && ejecutadas.contains(t.getDestinoId()))
                        ? Math.max(1, durationsByAct.getOrDefault(t.getDestinoId(), List.of()).size())
                        : 0;
                transitionCounts.put(t.getId(), freq);
            }
        }

        return AnalysisResultDTO.HeatmapResult.builder()
                .politicaId(politicaId)
                .nodes(nodeMetrics)
                .transitionCounts(transitionCounts)
                .build();
    }

    private double calcularCostoHoraPromedioBob(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) return 55.0;
        List<Cargo> cargos = cargoRepo.findByTenantId(tenantId);
        if (cargos == null || cargos.isEmpty()) return 55.0;
        double avgSalario = cargos.stream()
                .filter(c -> c.getSalarioBase() != null && c.getSalarioBase() > 0)
                .mapToDouble(Cargo::getSalarioBase)
                .average()
                .orElse(8800.0);
        return avgSalario / 160.0;
    }

    private Map<String, Double> cargarPromediosHistoricosPorActividad(String tenantId) {
        Map<String, List<Double>> byName = new HashMap<>();
        List<RegistroActividad> all = (tenantId != null && !tenantId.isBlank())
                ? registroRepo.findByTenantIdAndEstado(tenantId, EstadoRegistro.HECHO)
                : registroRepo.findByEstadoIn(List.of(EstadoRegistro.HECHO));
        for (RegistroActividad r : all) {
            if (tenantId != null && !tenantId.isBlank() && !tenantId.equals(r.getTenantId())) continue;
            if (r.getEstado() == EstadoRegistro.HECHO && r.getAsignadoEn() != null && r.getCompletadoEn() != null) {
                double mins = Math.max(0.5, Duration.between(r.getAsignadoEn(), r.getCompletadoEn()).toSeconds() / 60.0);
                if (r.getActividadId() != null) {
                    byName.computeIfAbsent(r.getActividadId(), k -> new ArrayList<>()).add(mins);
                }
                if (r.getActividadNombre() != null) {
                    byName.computeIfAbsent(r.getActividadNombre().toLowerCase(), k -> new ArrayList<>()).add(mins);
                }
            }
        }
        Map<String, Double> out = new HashMap<>();
        byName.forEach((k, v) -> out.put(k, v.stream().mapToDouble(Double::doubleValue).average().orElse(12.0)));
        return out;
    }

    private static class SimulationMetricPair {
        double avgTime;
        double avgCostBob;
        Map<String, Double> nodeAvgs;
    }

    private SimulationMetricPair ejecutarMonteCarloEmpirico(
            PoliticaDTO politica, int runs, Map<String, Double> empiricalMinutes, double hourlyCostBob) {
        SimulationMetricPair pair = new SimulationMetricPair();
        pair.nodeAvgs = new HashMap<>();
        if (politica == null || politica.getCalles() == null) return pair;

        Map<String, Actividad> nodeMap = new HashMap<>();
        politica.getCalles().forEach(c -> {
            if (c.getActividades() != null) c.getActividades().forEach(a -> nodeMap.put(a.getId(), a));
        });
        Map<String, List<String>> adj = new HashMap<>();
        nodeMap.keySet().forEach(id -> adj.put(id, new ArrayList<>()));
        if (politica.getTransiciones() != null) {
            for (Transicion t : politica.getTransiciones()) {
                if (nodeMap.containsKey(t.getOrigenId()) && nodeMap.containsKey(t.getDestinoId())) {
                    adj.get(t.getOrigenId()).add(t.getDestinoId());
                }
            }
        }
        List<String> starts = nodeMap.values().stream()
                .filter(a -> a.isEsInicial() || a.getTipo() == TipoActividad.INICIO)
                .map(Actividad::getId)
                .toList();
        if (starts.isEmpty()) return pair;

        Random rand = new Random(42);
        double totalMins = 0.0;
        double totalHumanMins = 0.0;
        Map<String, List<Double>> samples = new HashMap<>();

        for (int i = 0; i < runs; i++) {
            String curr = starts.get(rand.nextInt(starts.size()));
            double caseMins = 0.0;
            double humanMins = 0.0;
            int steps = 0;
            while (curr != null && steps < 300) {
                Actividad act = nodeMap.get(curr);
                if (act == null) break;
                double baseDur = empiricalMinutes.getOrDefault(act.getId(),
                        act.getNombre() != null ? empiricalMinutes.getOrDefault(act.getNombre().toLowerCase(), 14.0) : 14.0);
                double dur;
                if (act.getTipo() == TipoActividad.AGENTE_IA || act.getTipo() == TipoActividad.WEBHOOK) {
                    dur = 0.15; // Automatizado Zero-Touch
                } else if (act.getTipo() == TipoActividad.DECISION || act.getTipo() == TipoActividad.FORK
                        || act.getTipo() == TipoActividad.JOIN || act.getTipo() == TipoActividad.MERGE
                        || act.getTipo() == TipoActividad.FIN) {
                    dur = 0.05;
                } else {
                    dur = Math.max(1.0, baseDur * (0.75 + rand.nextDouble() * 0.5));
                    humanMins += dur;
                }
                caseMins += dur;
                samples.computeIfAbsent(curr, k -> new ArrayList<>()).add(dur);

                if (act.isEsFinal() || act.getTipo() == TipoActividad.FIN || adj.get(curr).isEmpty()) break;
                List<String> nexts = adj.get(curr);
                curr = nexts.get(rand.nextInt(nexts.size()));
                steps++;
            }
            totalMins += caseMins;
            totalHumanMins += humanMins;
        }
        pair.avgTime = totalMins / runs;
        pair.avgCostBob = (totalHumanMins / runs / 60.0) * hourlyCostBob;
        samples.forEach((k, v) -> pair.nodeAvgs.put(k, round2(v.stream().mapToDouble(Double::doubleValue).average().orElse(0.0))));
        return pair;
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
