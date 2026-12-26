package com.bpm.inteligente.service;

import com.bpm.inteligente.dto.SyncRequestDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisTemplate;

import java.util.List;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class SyncQueueServiceTest {

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ListOperations<String, Object> listOperations;

    @Mock
    private TramiteService tramiteService;

    @InjectMocks
    private SyncQueueProducer syncQueueProducer;

    private SyncQueueConsumer syncQueueConsumer;

    @BeforeEach
    public void setUp() {
        // Since we inject mock RedisTemplate, we need it to return listOperations
        lenient().when(redisTemplate.opsForList()).thenReturn(listOperations);
        syncQueueConsumer = new SyncQueueConsumer(redisTemplate, tramiteService);
    }

    @Test
    public void testEnqueueSingleRequest() {
        SyncRequestDTO request = new SyncRequestDTO("politica-1", "user-1", "client-1", "doc-123", "Juan Perez", "off-id-abc");

        syncQueueProducer.enqueue(request);

        verify(listOperations, times(1)).rightPush("sync:tramites:queue", request);
    }

    @Test
    public void testEnqueueAllRequests() {
        SyncRequestDTO request1 = new SyncRequestDTO("politica-1", "user-1", "client-1", "doc-1", "Juan", "off-1");
        SyncRequestDTO request2 = new SyncRequestDTO("politica-2", "user-2", "client-2", "doc-2", "Diego", "off-2");
        List<SyncRequestDTO> list = List.of(request1, request2);

        syncQueueProducer.enqueueAll(list);

        verify(listOperations, times(1)).rightPush("sync:tramites:queue", request1);
        verify(listOperations, times(1)).rightPush("sync:tramites:queue", request2);
    }

    @Test
    public void testConsumeQueueSuccessfully() {
        SyncRequestDTO request = new SyncRequestDTO("politica-1", "user-1", "client-1", "doc-1", "Juan", "off-1");
        
        when(listOperations.rightPopAndLeftPush("sync:tramites:queue", "sync:tramites:processing"))
                .thenReturn(request);

        syncQueueConsumer.processQueue();

        verify(tramiteService, times(1)).iniciar(
                "politica-1",
                "user-1",
                "client-1",
                "doc-1",
                "Juan"
        );
        verify(listOperations, times(1)).remove("sync:tramites:processing", 1L, request);
    }

    @Test
    public void testConsumeQueueHandlesExceptions() {
        SyncRequestDTO request = new SyncRequestDTO("politica-1", "user-1", "client-1", "doc-1", "Juan", "off-1");
        
        when(listOperations.rightPopAndLeftPush("sync:tramites:queue", "sync:tramites:processing"))
                .thenReturn(request);

        // Make tramiteService throw exception to verify that loop handles it and doesn't crash
        doThrow(new RuntimeException("Simulated error in DB persistence"))
                .when(tramiteService).iniciar(anyString(), anyString(), anyString(), anyString(), anyString());

        syncQueueConsumer.processQueue();

        verify(tramiteService, times(1)).iniciar(
                "politica-1",
                "user-1",
                "client-1",
                "doc-1",
                "Juan"
        );
        verify(listOperations, times(1)).remove("sync:tramites:processing", 1L, request);
    }
}
