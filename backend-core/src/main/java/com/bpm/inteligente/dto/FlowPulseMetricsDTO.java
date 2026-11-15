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
public class FlowPulseMetricsDTO {
    private Map<String, Object> kpis;
    private List<Map<String, Object>> departamentos;
    private Map<String, Object> diagnosticoEspera;
    private Map<String, Object> evolucionSemanas;
    private List<Map<String, Object>> alertas;
    private List<Map<String, Object>> tramitesDesglose;
    private List<Map<String, Object>> politicasDisponibles;
}
