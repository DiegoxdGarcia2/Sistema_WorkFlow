package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.Tramite;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.dto.SocketMessageDTO;
import com.bpm.inteligente.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final RedisTemplate<String, Object> redisTemplate;
    private final UsuarioRepository usuarioRepo;
    private final FirebaseMessagingService firebaseMessagingService;
    private final SimpMessagingTemplate messagingTemplate;

    public boolean isFirebaseReady() {
        return firebaseMessagingService.isFirebaseReady();
    }

    /**
     * Escala una alerta SLA vencido (100%) a los administradores del tenant vía WebSocket y FCM.
     */
    public void enviarAlertaSlaAdministradores(Tramite tramite, String actividadNombre, int slaMinutos, long minutosTranscurridos) {
        if (tramite == null || tramite.getTenantId() == null) return;
        String msg = String.format("ESCALAMIENTO SLA (100%%): La tarea '%s' del trámite %s superó %d min (%d min transcurridos).",
                actividadNombre != null ? actividadNombre : "Actividad",
                tramite.getCodigoSeguimiento() != null ? tramite.getCodigoSeguimiento() : tramite.getId(),
                slaMinutos,
                minutosTranscurridos);

        Map<String, Object> payload = new HashMap<>();
        payload.put("tramiteId", tramite.getId());
        payload.put("codigoSeguimiento", tramite.getCodigoSeguimiento());
        payload.put("tenantId", tramite.getTenantId());
        payload.put("actividadNombre", actividadNombre);
        payload.put("slaMinutos", slaMinutos);
        payload.put("minutosTranscurridos", minutosTranscurridos);
        payload.put("mensaje", msg);

        SocketMessageDTO socketMsg = SocketMessageDTO.builder()
                .type("SLA_BREACH_ESCALAMIENTO")
                .payload(payload)
                .build();

        String topic = "/topic/tenant/" + tramite.getTenantId() + "/sla-alerts";
        try {
            messagingTemplate.convertAndSend(topic, socketMsg);
        } catch (Exception e) {
            log.debug("No se pudo publicar alerta SLA en '{}': {}", topic, e.getMessage());
        }

        try {
            List<Usuario> admins = usuarioRepo.findByTenantIdAndRol(
                    tramite.getTenantId(), com.bpm.inteligente.domain.enums.RolUsuario.ADMINISTRADOR);
            if (admins != null) {
                Map<String, String> fcmData = Map.of(
                        "tramiteId", tramite.getId() != null ? tramite.getId() : "",
                        "type", "SLA_BREACH_ESCALAMIENTO",
                        "mensaje", msg
                );
                for (Usuario admin : admins) {
                    if (admin.isActivo() && admin.getFcmToken() != null && !admin.getFcmToken().isBlank()) {
                        firebaseMessagingService.enviarNotificacionPush(
                                admin.getFcmToken(),
                                "Escalamiento SLA Vencido",
                                msg,
                                fcmData
                        );
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Error enviando push de escalamiento SLA a administradores: {}", e.getMessage());
        }
    }

    private boolean publicarEnWebSocket(String clienteId, SocketMessageDTO socketMessage) {
        String channel = "websocket:tramite:cliente:" + clienteId;
        String destination = "/topic/tramite/cliente/" + clienteId;
        try {
            redisTemplate.convertAndSend(channel, socketMessage);
            return true;
        } catch (Exception e) {
            log.debug("Redis no disponible para '{}'. Entregando directamente en '{}': {}",
                    channel, destination, e.getMessage());
            try {
                messagingTemplate.convertAndSend(destination, socketMessage);
                return true;
            } catch (Exception wsEx) {
                log.error("Fallo al entregar notificación directa por WebSocket STOMP", wsEx);
                return false;
            }
        }
    }

    /**
     * Envía una notificación en tiempo real por Redis/WebSocket al cliente correspondiente
     * y por notificación Push vía Firebase (FCM).
     */
    public void enviarNotificacionTramite(Tramite tramite, String tipo, String mensaje) {
        if (tramite.getClienteId() == null || tramite.getClienteId().trim().isEmpty()) {
            log.warn("El trámite {} no posee clienteId asociado, se omite la notificación.", tramite.getId());
            return;
        }

        Map<String, Object> payload = new HashMap<>();
        payload.put("tramiteId", tramite.getId());
        payload.put("codigoSeguimiento", tramite.getCodigoSeguimiento());
        payload.put("politicaId", tramite.getPoliticaId());
        payload.put("estado", tramite.getEstado().name());
        payload.put("mensaje", mensaje);

        SocketMessageDTO socketMessage = SocketMessageDTO.builder()
                .type(tipo)
                .payload(payload)
                .build();

        log.info("Publicando notificación para cliente '{}': {}", tramite.getClienteId(), mensaje);
        publicarEnWebSocket(tramite.getClienteId(), socketMessage);

        // --- ENVIAR NOTIFICACIÓN PUSH VÍA FIREBASE (FCM) ---
        try {
            List<Usuario> usuarios = usuarioRepo.findByClienteId(tramite.getClienteId());
            if (usuarios != null && !usuarios.isEmpty()) {
                String title = resolverTituloPorTipo(tipo);

                Map<String, String> fcmData = new HashMap<>();
                fcmData.put("tramiteId", tramite.getId() != null ? tramite.getId() : "");
                fcmData.put("type", tipo != null ? tipo : "");
                fcmData.put("mensaje", mensaje != null ? mensaje : "");

                for (Usuario user : usuarios) {
                    if (user.getFcmToken() != null && !user.getFcmToken().trim().isEmpty()) {
                        firebaseMessagingService.enviarNotificacionPush(
                                user.getFcmToken(),
                                title,
                                mensaje,
                                fcmData
                        );
                    }
                }
            }
        } catch (Exception e) {
            log.error("Error al procesar el envío de notificación push", e);
        }
    }

    /**
     * Envía una notificación para solicitar documentos de prerrequisitos o un paso del trámite.
     */
    public void enviarNotificacionDocumentoRequerido(Tramite tramite, String tipo, String mensaje, List<String> documentosRequeridos, String actividadNombre) {
        if (tramite.getClienteId() == null || tramite.getClienteId().trim().isEmpty()) {
            log.warn("El trámite {} no posee clienteId asociado, se omite la notificación.", tramite.getId());
            return;
        }

        Map<String, Object> payload = new HashMap<>();
        payload.put("tramiteId", tramite.getId());
        payload.put("codigoSeguimiento", tramite.getCodigoSeguimiento());
        payload.put("politicaId", tramite.getPoliticaId());
        payload.put("estado", tramite.getEstado().name());
        payload.put("mensaje", mensaje);
        payload.put("documentosRequeridos", documentosRequeridos);
        if (actividadNombre != null) {
            payload.put("actividadNombre", actividadNombre);
        }

        SocketMessageDTO socketMessage = SocketMessageDTO.builder()
                .type(tipo)
                .payload(payload)
                .build();

        log.info("Publicando notificación de documentos requeridos para cliente '{}': {}", tramite.getClienteId(), mensaje);
        publicarEnWebSocket(tramite.getClienteId(), socketMessage);

        // --- ENVIAR NOTIFICACIÓN PUSH VÍA FIREBASE (FCM) ---
        try {
            List<Usuario> usuarios = usuarioRepo.findByClienteId(tramite.getClienteId());
            if (usuarios != null && !usuarios.isEmpty()) {
                String title = "Se requiere un documento";
                if ("PREREQUISITOS_REQUERIDOS".equals(tipo)) {
                    title = "Documentos Requeridos";
                } else if ("DOCUMENTO_REQUERIDO_PASO".equals(tipo)) {
                    title = "Se Requiere un Documento";
                }

                Map<String, String> fcmData = new HashMap<>();
                fcmData.put("tramiteId", tramite.getId() != null ? tramite.getId() : "");
                fcmData.put("type", tipo != null ? tipo : "");
                fcmData.put("mensaje", mensaje != null ? mensaje : "");
                if (documentosRequeridos != null) {
                    fcmData.put("documentosRequeridos", String.join(",", documentosRequeridos));
                }
                if (actividadNombre != null) {
                    fcmData.put("actividadNombre", actividadNombre);
                }

                for (Usuario user : usuarios) {
                    if (user.getFcmToken() != null && !user.getFcmToken().trim().isEmpty()) {
                        firebaseMessagingService.enviarNotificacionPush(
                                user.getFcmToken(),
                                title,
                                mensaje,
                                fcmData
                        );
                    }
                }
            }
        } catch (Exception e) {
            log.error("Error al procesar el envío de notificación push de documentos", e);
        }
    }

    /**
     * Dispara un simulacro real de notificación Push FCM + WebSocket STOMP para demostraciones.
     */
    public Map<String, Object> enviarNotificacionSimulacro(
            Usuario user,
            String tipo,
            String tramiteId,
            String titulo,
            String mensaje) {
        String clienteId = (user.getClienteId() != null && !user.getClienteId().isBlank())
                ? user.getClienteId()
                : user.getId();
        String safeType = (tipo != null && !tipo.isBlank()) ? tipo : "TRAMITE_PASO_ACTUALIZADO";
        String safeTitle = (titulo != null && !titulo.isBlank()) ? titulo : resolverTituloPorTipo(safeType);
        String safeMessage = (mensaje != null && !mensaje.isBlank())
                ? mensaje
                : "Tu trámite avanzó a la siguiente etapa y está listo para revisión.";
        String safeTramiteId = tramiteId != null ? tramiteId : "";

        Map<String, Object> payload = new HashMap<>();
        payload.put("tramiteId", safeTramiteId);
        payload.put("mensaje", safeMessage);
        payload.put("simulacro", true);

        SocketMessageDTO socketMessage = SocketMessageDTO.builder()
                .type(safeType)
                .payload(payload)
                .build();

        String wsChannel = "/topic/tramite/cliente/" + clienteId;
        boolean websocketSent = publicarEnWebSocket(clienteId, socketMessage);

        boolean firebaseReady = firebaseMessagingService.isFirebaseReady();
        boolean tokenPresent = user.getFcmToken() != null && !user.getFcmToken().isBlank();
        boolean fcmSent = false;
        String fcmMessageId = null;
        String fcmError = null;

        if (firebaseReady && tokenPresent) {
            Map<String, String> fcmData = new HashMap<>();
            fcmData.put("tramiteId", safeTramiteId);
            fcmData.put("type", safeType);
            fcmData.put("mensaje", safeMessage);
            fcmData.put("simulacro", "true");
            try {
                fcmMessageId = firebaseMessagingService.enviarNotificacionPushConResultado(
                        user.getFcmToken(),
                        safeTitle,
                        safeMessage,
                        fcmData
                );
                fcmSent = true;
            } catch (Exception ex) {
                fcmError = ex.getMessage();
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("success", websocketSent || fcmSent);
        result.put("firebaseInitialized", firebaseReady);
        result.put("fcmTokenRegistered", tokenPresent);
        result.put("fcmSent", fcmSent);
        result.put("fcmMessageId", fcmMessageId);
        result.put("fcmError", fcmError);
        result.put("websocketSent", websocketSent);
        result.put("websocketChannel", wsChannel);
        result.put("type", safeType);
        result.put("title", safeTitle);
        result.put("message", safeMessage);
        result.put("tramiteId", safeTramiteId);
        return result;
    }

    private String resolverTituloPorTipo(String tipo) {
        if (tipo == null) return "Actualización de Trámite";
        return switch (tipo.toUpperCase()) {
            case "TRAMITE_INICIADO" -> "Nuevo Trámite Iniciado";
            case "TRAMITE_EN_PROGRESO" -> "Trámite en Progreso";
            case "TRAMITE_PASO_ACTUALIZADO" -> "Trámite Avanzado";
            case "TRAMITE_COMPLETADO" -> "¡Trámite Completado!";
            case "TRAMITE_CANCELADO" -> "Trámite Cancelado";
            case "PREREQUISITOS_REQUERIDOS" -> "Documentos Requeridos";
            case "DOCUMENTO_REQUERIDO_PASO" -> "Se Requiere un Documento";
            default -> "Actualización de Trámite";
        };
    }
}
