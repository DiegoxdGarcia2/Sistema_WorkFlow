package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.Tramite;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.domain.enums.EstadoTramite;
import com.bpm.inteligente.dto.SocketMessageDTO;
import com.bpm.inteligente.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    @Mock private RedisTemplate<String, Object> redisTemplate;
    @Mock private UsuarioRepository usuarioRepo;
    @Mock private FirebaseMessagingService firebaseMessagingService;
    @Mock private SimpMessagingTemplate messagingTemplate;

    private NotificationService notificationService;

    @BeforeEach
    void setUp() {
        notificationService = new NotificationService(
                redisTemplate, usuarioRepo, firebaseMessagingService, messagingTemplate);
    }

    @Test
    void enviarNotificacionTramiteFallsBackToDirectWebSocketWhenRedisUnavailable() {
        Tramite tramite = Tramite.builder()
                .id("tr-10")
                .politicaId("pol-1")
                .clienteId("client-cre-0")
                .codigoSeguimiento("IME-10001")
                .estado(EstadoTramite.EN_PROGRESO)
                .build();

        doThrow(new RuntimeException("Redis unreachable"))
                .when(redisTemplate).convertAndSend(anyString(), any());
        when(usuarioRepo.findByClienteId("client-cre-0")).thenReturn(List.of());

        notificationService.enviarNotificacionTramite(
                tramite, "TRAMITE_PASO_ACTUALIZADO", "Avanzó a inspección");

        verify(messagingTemplate).convertAndSend(
                eq("/topic/tramite/cliente/client-cre-0"), any(SocketMessageDTO.class));
    }

    @Test
    void enviarNotificacionSimulacroSendsFcmAndWebSocketWhenTokenPresent() throws Exception {
        Usuario user = Usuario.builder()
                .id("usr-1")
                .clienteId("client-cre-0")
                .fcmToken("token-fcm-valido-123")
                .build();

        when(firebaseMessagingService.isFirebaseReady()).thenReturn(true);
        when(firebaseMessagingService.enviarNotificacionPushConResultado(
                eq("token-fcm-valido-123"), anyString(), anyString(), anyMap()))
                .thenReturn("projects/smartflow-demo/messages/msg-999");

        Map<String, Object> res = notificationService.enviarNotificacionSimulacro(
                user, "TRAMITE_COMPLETADO", "tr-99", "Simulacro", "Completado");

        assertEquals(true, res.get("success"));
        assertEquals(true, res.get("firebaseInitialized"));
        assertEquals(true, res.get("fcmTokenRegistered"));
        assertEquals(true, res.get("fcmSent"));
        assertEquals("projects/smartflow-demo/messages/msg-999", res.get("fcmMessageId"));
        assertEquals(true, res.get("websocketSent"));
        assertEquals("/topic/tramite/cliente/client-cre-0", res.get("websocketChannel"));
    }

    @Test
    void enviarNotificacionSimulacroReportsMissingTokenGracefully() {
        Usuario user = Usuario.builder()
                .id("usr-1")
                .clienteId("client-cre-0")
                .fcmToken(null)
                .build();

        when(firebaseMessagingService.isFirebaseReady()).thenReturn(true);
        doThrow(new RuntimeException("No Redis"))
                .when(redisTemplate).convertAndSend(anyString(), any());

        Map<String, Object> res = notificationService.enviarNotificacionSimulacro(
                user, "PREREQUISITOS_REQUERIDOS", "tr-1", "Docs", "Falta CI");

        assertEquals(true, res.get("success"));
        assertEquals(true, res.get("websocketSent"));
        assertEquals(false, res.get("fcmTokenRegistered"));
        assertEquals(false, res.get("fcmSent"));
        assertNull(res.get("fcmMessageId"));
        verify(messagingTemplate).convertAndSend(
                eq("/topic/tramite/cliente/client-cre-0"), any(SocketMessageDTO.class));
    }
}
