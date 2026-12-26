package com.bpm.inteligente.controller;

import com.bpm.inteligente.dto.AnalysisResultDTO;
import com.bpm.inteligente.dto.PoliticaDTO;
import com.bpm.inteligente.repository.PoliticaNegocioRepository;
import com.bpm.inteligente.security.TenantAccessGuard;
import com.bpm.inteligente.service.MlAnalysisService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/ml")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
public class MlAnalysisController {

    private final MlAnalysisService mlAnalysisService;

    @Autowired(required = false)
    private TenantAccessGuard tenantAccessGuard;

    @Autowired(required = false)
    private PoliticaNegocioRepository politicaRepo;

    private void verificarPoliticaTenant(String politicaId) {
        if (tenantAccessGuard == null || politicaRepo == null || politicaId == null || politicaId.isBlank() || "null".equals(politicaId)) {
            return;
        }
        politicaRepo.findById(politicaId).ifPresent(p -> tenantAccessGuard.requireTenantMatch(p.getTenantId()));
    }

    @PostMapping("/analyze")
    public ResponseEntity<AnalysisResultDTO> analyze(@RequestBody PoliticaDTO politica) {
        if (tenantAccessGuard != null && politica != null) {
            tenantAccessGuard.requireTenantMatch(politica.getTenantId());
        }
        AnalysisResultDTO result = mlAnalysisService.analyze(politica);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/analyze-real/{politicaId}")
    public ResponseEntity<AnalysisResultDTO> analyzeReal(@PathVariable String politicaId) {
        verificarPoliticaTenant(politicaId);
        AnalysisResultDTO result = mlAnalysisService.analyzeRealData(politicaId);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/insights")
    public ResponseEntity<com.bpm.inteligente.dto.InsightsResultDTO> getInsights(@RequestParam(required = false) String politicaId) {
        verificarPoliticaTenant(politicaId);
        com.bpm.inteligente.dto.InsightsResultDTO result = mlAnalysisService.obtenerInsights(politicaId);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/flowpulse-metrics")
    public ResponseEntity<com.bpm.inteligente.dto.FlowPulseMetricsDTO> getFlowPulseMetrics(
            @RequestParam(required = false) String politicaId,
            @RequestParam(required = false) Double slaHorasMeta,
            @RequestParam(required = false) String cluster) {
        verificarPoliticaTenant(politicaId);
        com.bpm.inteligente.dto.FlowPulseMetricsDTO result =
                mlAnalysisService.obtenerFlowPulseMetrics(politicaId, slaHorasMeta, cluster);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/simulate")
    public ResponseEntity<AnalysisResultDTO.SimulationResult> simulate(@RequestBody SimulationRequest request) {
        if (tenantAccessGuard != null && request.getPolitica() != null) {
            tenantAccessGuard.requireTenantMatch(request.getPolitica().getTenantId());
        }
        int clamped = Math.max(1, Math.min(request.getInstances(), 5000));
        AnalysisResultDTO.SimulationResult result = mlAnalysisService.simulate(request.getPolitica(), clamped);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/what-if")
    public ResponseEntity<AnalysisResultDTO.WhatIfComparisonResult> simulateWhatIf(@RequestBody WhatIfRequest request) {
        if (tenantAccessGuard != null && request.getPoliticaPropuesta() != null) {
            tenantAccessGuard.requireTenantMatch(request.getPoliticaPropuesta().getTenantId());
        }
        verificarPoliticaTenant(request.getPoliticaBaselineId());
        int clamped = Math.max(1, Math.min(request.getInstances(), 5000));
        return ResponseEntity.ok(mlAnalysisService.simularWhatIf(
                request.getPoliticaPropuesta(), request.getPoliticaBaselineId(), clamped));
    }

    @GetMapping("/heatmap/{politicaId}")
    public ResponseEntity<AnalysisResultDTO.HeatmapResult> getHeatmap(@PathVariable String politicaId) {
        verificarPoliticaTenant(politicaId);
        return ResponseEntity.ok(mlAnalysisService.obtenerMapaCalor(politicaId));
    }

    @Data
    public static class SimulationRequest {
        private PoliticaDTO politica;
        private int instances = 1000;
    }

    @Data
    public static class WhatIfRequest {
        private PoliticaDTO politicaPropuesta;
        private String politicaBaselineId;
        private int instances = 500;
    }
}
