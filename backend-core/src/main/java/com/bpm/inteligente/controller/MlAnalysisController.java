package com.bpm.inteligente.controller;

import com.bpm.inteligente.dto.AnalysisResultDTO;
import com.bpm.inteligente.dto.PoliticaDTO;
import com.bpm.inteligente.service.MlAnalysisService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/ml")
@RequiredArgsConstructor
public class MlAnalysisController {

    private final MlAnalysisService mlAnalysisService;

    @PostMapping("/analyze")
    public ResponseEntity<AnalysisResultDTO> analyze(@RequestBody PoliticaDTO politica) {
        AnalysisResultDTO result = mlAnalysisService.analyze(politica);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/analyze-real/{politicaId}")
    public ResponseEntity<AnalysisResultDTO> analyzeReal(@PathVariable String politicaId) {
        AnalysisResultDTO result = mlAnalysisService.analyzeRealData(politicaId);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/insights")
    public ResponseEntity<com.bpm.inteligente.dto.InsightsResultDTO> getInsights(@RequestParam(required = false) String politicaId) {
        com.bpm.inteligente.dto.InsightsResultDTO result = mlAnalysisService.obtenerInsights(politicaId);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/flowpulse-metrics")
    public ResponseEntity<com.bpm.inteligente.dto.FlowPulseMetricsDTO> getFlowPulseMetrics(
            @RequestParam(required = false) String politicaId,
            @RequestParam(required = false) Double slaHorasMeta,
            @RequestParam(required = false) String cluster) {
        com.bpm.inteligente.dto.FlowPulseMetricsDTO result =
                mlAnalysisService.obtenerFlowPulseMetrics(politicaId, slaHorasMeta, cluster);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/simulate")
    public ResponseEntity<AnalysisResultDTO.SimulationResult> simulate(@RequestBody SimulationRequest request) {
        AnalysisResultDTO.SimulationResult result = mlAnalysisService.simulate(request.getPolitica(), request.getInstances());
        return ResponseEntity.ok(result);
    }

    @PostMapping("/what-if")
    public ResponseEntity<AnalysisResultDTO.WhatIfComparisonResult> simulateWhatIf(@RequestBody WhatIfRequest request) {
        return ResponseEntity.ok(mlAnalysisService.simularWhatIf(
                request.getPoliticaPropuesta(), request.getPoliticaBaselineId(), request.getInstances()));
    }

    @GetMapping("/heatmap/{politicaId}")
    public ResponseEntity<AnalysisResultDTO.HeatmapResult> getHeatmap(@PathVariable String politicaId) {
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
