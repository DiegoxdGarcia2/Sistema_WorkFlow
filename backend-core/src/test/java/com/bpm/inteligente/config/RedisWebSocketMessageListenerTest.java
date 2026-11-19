package com.bpm.inteligente.config;

import com.bpm.inteligente.dto.ColaboradorDTO;
import com.bpm.inteligente.dto.SocketMessageDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class RedisWebSocketMessageListenerTest {

    @Mock
    private SimpMessagingTemplate messagingTemplate;

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @SuppressWarnings("rawtypes")
    @Mock
    private RedisSerializer valueSerializer;

    @InjectMocks
    private RedisWebSocketMessageListener listener;

    @Test
    public void testOnMessageSuccessfullyBroadcasts() {
        String channelName = "websocket:politica:abc-123";
        byte[] bodyBytes = new byte[]{1, 2, 3};
        
        Message message = mock(Message.class);
        when(message.getChannel()).thenReturn(channelName.getBytes());
        when(message.getBody()).thenReturn(bodyBytes);

        SocketMessageDTO socketMessage = SocketMessageDTO.builder()
                .type("ROOM_STATE")
                .colaborador(new ColaboradorDTO("u1", "Diego", "red", "D", null))
                .payload("test")
                .build();

        when(redisTemplate.getValueSerializer()).thenReturn(valueSerializer);
        when(valueSerializer.deserialize(bodyBytes)).thenReturn(socketMessage);

        listener.onMessage(message, null);

        verify(messagingTemplate, times(1)).convertAndSend("/topic/politica/abc-123", socketMessage);
    }
}
