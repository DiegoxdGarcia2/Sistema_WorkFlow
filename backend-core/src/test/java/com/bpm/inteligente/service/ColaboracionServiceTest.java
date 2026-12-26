package com.bpm.inteligente.service;

import com.bpm.inteligente.dto.ColaboradorDTO;
import com.bpm.inteligente.dto.SocketMessageDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ColaboracionServiceTest {

    @Mock private RedisTemplate<String, Object> redisTemplate;
    @Mock private HashOperations<String, Object, Object> hashOperations;
    @Mock private ValueOperations<String, Object> valueOperations;
    @Mock private SimpMessagingTemplate messagingTemplate;

    private ColaboracionService colaboracionService;

    @BeforeEach
    void setUp() {
        colaboracionService = new ColaboracionService(redisTemplate, messagingTemplate);
    }

    @Test
    void publishToDocRoomDeliversDirectlyViaStompWhenRedisUnavailable() {
        doThrow(new RedisConnectionFailureException("Unable to connect to 127.0.0.1:6379"))
                .when(redisTemplate).convertAndSend(anyString(), any());

        SocketMessageDTO msg = SocketMessageDTO.builder()
                .type("YJS_UPDATE")
                .colaborador(ColaboradorDTO.builder().id("u-1").nombre("Diego").build())
                .payload(Map.of("syncType", "UPDATE", "base64Data", "AQID"))
                .build();

        colaboracionService.publishToDocRoom("doc-tiptap-1", msg);

        verify(messagingTemplate, times(1))
                .convertAndSend(eq("/topic/documento/doc-tiptap-1"), eq(msg));
    }

    @Test
    void joinAndLeaveDocRoomWorkInMemoryWhenRedisUnavailable() {
        when(redisTemplate.opsForHash()).thenThrow(new RedisConnectionFailureException("No Redis"));

        ColaboradorDTO col1 = ColaboradorDTO.builder().id("u-1").nombre("Diego").build();
        ColaboradorDTO col2 = ColaboradorDTO.builder().id("u-2").nombre("David").build();

        Set<ColaboradorDTO> afterJoin1 = colaboracionService.joinDocRoom("doc-1", col1, "sess-1");
        Set<ColaboradorDTO> afterJoin2 = colaboracionService.joinDocRoom("doc-1", col2, "sess-2");

        assertEquals(1, afterJoin1.size());
        assertEquals(2, afterJoin2.size());

        Set<ColaboradorDTO> afterLeave = colaboracionService.leaveDocRoom("doc-1", "u-1");
        assertEquals(1, afterLeave.size());
        assertEquals("u-2", afterLeave.iterator().next().getId());
    }

    @Test
    void joinAndPublishPoliticaRoomDeliverDirectlyWhenRedisUnavailable() {
        when(redisTemplate.opsForHash()).thenThrow(new RedisConnectionFailureException("No Redis"));
        doThrow(new RedisConnectionFailureException("No Redis"))
                .when(redisTemplate).convertAndSend(anyString(), any());

        ColaboradorDTO col = ColaboradorDTO.builder().id("u-1").nombre("Diego").build();
        Set<ColaboradorDTO> roomUsers = colaboracionService.joinRoom("pol-1", col, "sess-p1");
        assertEquals(1, roomUsers.size());

        SocketMessageDTO cursorMsg = SocketMessageDTO.builder()
                .type("CURSOR_MOVED")
                .colaborador(col)
                .payload(Map.of("x", 120, "y", 240))
                .build();
        colaboracionService.publishToRoom("pol-1", cursorMsg);

        verify(messagingTemplate, times(1))
                .convertAndSend(eq("/topic/politica/pol-1"), eq(cursorMsg));
    }
}
