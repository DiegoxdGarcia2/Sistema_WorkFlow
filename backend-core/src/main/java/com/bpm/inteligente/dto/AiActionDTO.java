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
public class AiActionDTO {
    private String explicacion;
    private String respuestaConversacional;
    private List<String> sugerencias;
    private boolean necesitaConfirmacion;
    private String preguntaClarificacion;
    private List<AiAction> acciones;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AiAction {
        private String tipo;
        private Map<String, Object> params;
    }
}
