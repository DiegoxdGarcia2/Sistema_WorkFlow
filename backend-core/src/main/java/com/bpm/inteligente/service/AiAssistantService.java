package com.bpm.inteligente.service;

import com.bpm.inteligente.config.TenantContext;
import com.bpm.inteligente.dto.AiActionDTO;
import com.bpm.inteligente.dto.AiCommandDTO;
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

import java.util.*;

/**
 * Servicio de Asistente IA para el Diseñador BPM (comandos y co-diseño conversacional por chat o voz).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiAssistantService {

    private final ObjectMapper objectMapper;

    @Value("${ai.microservice.url:http://localhost:8000}")
    private String aiMicroserviceUrl;

    @Value("${ai.microservice.secret:dev_secret_local_only}")
    private String aiApiSecret;

    @Autowired(required = false)
    @Qualifier("aiRestTemplate")
    private RestTemplate aiRestTemplate;

    private final RestTemplate fallbackRestTemplate = new RestTemplate();

    private RestTemplate client() {
        return aiRestTemplate != null ? aiRestTemplate : fallbackRestTemplate;
    }

    public AiActionDTO ejecutarComando(AiCommandDTO request) {
        return postAssistantEndpoint("/api/ai/assistant/prompt", request, false);
    }

    public AiActionDTO conversar(AiCommandDTO request) {
        return postAssistantEndpoint("/api/ai/assistant/converse", request, true);
    }

    private AiActionDTO postAssistantEndpoint(String path, AiCommandDTO request, boolean conversational) {
        try {
            String base = aiMicroserviceUrl != null && !aiMicroserviceUrl.isBlank()
                    ? aiMicroserviceUrl.replaceAll("/+$", "")
                    : "http://localhost:8000";
            String url = base + path;
            log.info("Delegando asistente IA al microservicio Python: {}", url);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-API-Secret", aiApiSecret != null ? aiApiSecret : "dev_secret_local_only");

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("instruccion", request.getInstruccion());
            payload.put("politicaId", request.getPoliticaId());
            if (request.getContexto() != null) {
                payload.put("contexto", request.getContexto());
            }
            if (request.getHistorial() != null) {
                payload.put("historial", request.getHistorial());
            }
            if (request.getSessionId() != null) {
                payload.put("sessionId", request.getSessionId());
            }
            if (request.getMode() != null) {
                payload.put("mode", request.getMode());
            }
            String tenantId = TenantContext.getCurrentTenant();
            if (tenantId != null && !tenantId.isBlank()) {
                payload.put("tenantId", tenantId);
            }

            ResponseEntity<AiActionDTO> response = client().postForEntity(
                    url, new HttpEntity<>(payload, headers), AiActionDTO.class);

            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                AiActionDTO body = response.getBody();
                if (body.getRespuestaConversacional() == null && body.getExplicacion() != null) {
                    body.setRespuestaConversacional(body.getExplicacion());
                }
                if (body.getExplicacion() == null && body.getRespuestaConversacional() != null) {
                    body.setExplicacion(body.getRespuestaConversacional());
                }
                return body;
            }
            log.warn("Microservicio Python respondió con status {}, usando fallback local", response.getStatusCode());
            return fallbackLocal(request, conversational);
        } catch (Exception e) {
            log.warn("Microservicio Python no disponible ({}), usando fallback local", e.getMessage());
            return fallbackLocal(request, conversational);
        }
    }

    private AiActionDTO fallbackLocal(AiCommandDTO req, boolean conversational) {
        String instruccion = req != null && req.getInstruccion() != null ? req.getInstruccion() : "";
        String i = instruccion.toLowerCase(Locale.ROOT);
        List<AiActionDTO.AiAction> acciones = new ArrayList<>();

        if (i.contains("crea") || i.contains("agrega") || i.contains("añade")) {
            if (i.contains("calle") || i.contains("área") || i.contains("area") || i.contains("carril")) {
                acciones.add(AiActionDTO.AiAction.builder()
                        .tipo("CREAR_CALLE")
                        .params(Map.of("nombre", "Nueva Área (Asistente Offline)"))
                        .build());
            } else if (i.contains("decis") || i.contains("rombo")) {
                acciones.add(AiActionDTO.AiAction.builder()
                        .tipo("CREAR_NODO")
                        .params(Map.of("tipo", "DECISION", "nombre", "Decisión"))
                        .build());
            } else if (i.contains("webhook")) {
                acciones.add(AiActionDTO.AiAction.builder()
                        .tipo("CREAR_NODO")
                        .params(Map.of("tipo", "WEBHOOK", "nombre", "Integración Webhook"))
                        .build());
            } else if (i.contains("agente") || i.contains("ia")) {
                acciones.add(AiActionDTO.AiAction.builder()
                        .tipo("CREAR_NODO")
                        .params(Map.of("tipo", "AGENTE_IA", "nombre", "Agente IA"))
                        .build());
            } else if (i.contains("inicio")) {
                acciones.add(AiActionDTO.AiAction.builder()
                        .tipo("CREAR_NODO")
                        .params(Map.of("tipo", "INICIO", "nombre", "Inicio"))
                        .build());
            } else if (i.contains("fin")) {
                acciones.add(AiActionDTO.AiAction.builder()
                        .tipo("CREAR_NODO")
                        .params(Map.of("tipo", "FIN", "nombre", "Fin"))
                        .build());
            } else {
                acciones.add(AiActionDTO.AiAction.builder()
                        .tipo("CREAR_NODO")
                        .params(Map.of("tipo", "TAREA", "nombre", "Tarea Automática"))
                        .build());
            }
        }

        if (conversational) {
            if (!acciones.isEmpty()) {
                return AiActionDTO.builder()
                        .explicacion("Acción aplicada en modo local de respaldo.")
                        .respuestaConversacional("He añadido el elemento solicitado al lienzo en modo de respaldo local. ¿Qué paso sigue en el flujo?")
                        .sugerencias(List.of("Conectar con el siguiente nodo", "Agregar una decisión de aprobación", "Agregar evento de fin"))
                        .necesitaConfirmacion(false)
                        .acciones(acciones)
                        .build();
            }
            return AiActionDTO.builder()
                    .explicacion("Estoy en modo de respaldo mientras reconecta el motor de IA.")
                    .respuestaConversacional("Estoy temporalmente sin conexión con el motor LLM, pero puedo crear calles, tareas, decisiones, agentes IA o eventos de inicio/fin si me lo pides. ¿Qué elemento deseas añadir?")
                    .sugerencias(List.of("Agrega una calle de Finanzas", "Crea una tarea de revisión", "Agrega una decisión"))
                    .necesitaConfirmacion(false)
                    .acciones(List.of())
                    .build();
        }

        if (acciones.isEmpty()) {
            acciones.add(AiActionDTO.AiAction.builder()
                    .tipo("NOT_SUPPORTED")
                    .params(Map.of("razon", "Acción no soportada en el diseñador local."))
                    .build());
            return AiActionDTO.builder()
                    .explicacion("No entendí la instrucción o no está soportada en el modo local.")
                    .acciones(acciones)
                    .build();
        }

        return AiActionDTO.builder()
                .explicacion("Modo sin conexión. Usando procesamiento básico.")
                .acciones(acciones)
                .build();
    }
}
