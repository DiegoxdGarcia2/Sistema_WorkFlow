package com.bpm.inteligente.dto;

import lombok.Data;
import java.util.List;
import java.util.Map;

@Data
public class AiCommandDTO {
    private String politicaId;
    private String instruccion;
    private Map<String, Object> contexto; // El estado actual del diagrama ({ nodos, conexiones, calles })
    private List<ChatMessageDTO> historial;
    private String sessionId;
    private String mode; // "CHAT" o "VOICE"
}
