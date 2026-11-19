package com.bpm.inteligente.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AnalysisResultDTO {
    
    private List<Finding> findings;
    private SimulationResult simulation;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Finding {
        private String type;      // BOTTLENECK, ORPHAN, INFINITE_LOOP, DEAD_END, UNREACHABLE, INVALID_BPMN
        private String severity;  // CRITICAL, WARNING, INFO
        private String nodeId;
        private String message;
        private String suggestion;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SimulationResult {
        private double averageTotalTimeMinutes;
        private int simulatedInstances;
        private Map<String, Integer> bottleneckCounts;
        private Map<String, Double> averageNodeTimeMinutes;
        private int blockedInstances;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class WhatIfComparisonResult {
        private int simulatedInstances;
        private double baselineTimeMinutes;
        private double proposedTimeMinutes;
        private double timeReductionPercent;
        private double baselineCostBob;
        private double proposedCostBob;
        private double savingsBobPerCase;
        private double savingsUsdPerCase;
        private double baselineCostUsd;
        private double proposedCostUsd;
        private String resumenEjecutivo;
        private Map<String, Double> baselineNodeMinutes;
        private Map<String, Double> proposedNodeMinutes;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class HeatmapNodeMetric {
        private String nodeId;
        private String nombre;
        private int waitingCount;
        private int completedCount;
        private double avgMinutes;
        private int heatScore;      // 0..100
        private String level;       // LOW | MEDIUM | HIGH | CRITICAL
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class HeatmapResult {
        private String politicaId;
        private List<HeatmapNodeMetric> nodes;
        private Map<String, Integer> transitionCounts;
    }
}
