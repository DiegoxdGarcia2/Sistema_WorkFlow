package com.bpm.inteligente.service;

import com.bpm.inteligente.config.TenantContext;
import com.bpm.inteligente.domain.SyncDeadLetter;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.dto.SyncRequestDTO;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.exception.ResourceNotFoundException;
import com.bpm.inteligente.repository.SyncDeadLetterRepository;
import com.bpm.inteligente.repository.TramiteRepository;
import com.bpm.inteligente.repository.UsuarioRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Slf4j
@Service
public class SyncQueueConsumer implements SmartInitializingSingleton, DisposableBean {

    private final RedisTemplate<String, Object> redisTemplate;
    private final TramiteService tramiteService;

    @Autowired(required = false)
    private TramiteRepository tramiteRepo;

    @Autowired(required = false)
    private UsuarioRepository usuarioRepo;

    @Autowired(required = false)
    private SyncDeadLetterRepository deadLetterRepo;

    private static final String QUEUE_KEY = "sync:tramites:queue";
    private static final String PROCESSING_KEY = "sync:tramites:processing";
    private static final int MAX_RETRIES = 3;

    private ExecutorService executorService;
    private volatile boolean running = true;

    /** Constructor retrocompatible de 2 argumentos para pruebas unitarias */
    @Autowired
    public SyncQueueConsumer(RedisTemplate<String, Object> redisTemplate, TramiteService tramiteService) {
        this.redisTemplate = redisTemplate;
        this.tramiteService = tramiteService;
    }

    @Override
    public void afterSingletonsInstantiated() {
        log.info("Iniciando worker de sincronización offline reactivo (Redis RPOPLPUSH -> processing)...");
        recoverOrphanedProcessingItems();
        executorService = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "sync-queue-consumer");
            t.setDaemon(true);
            return t;
        });
        executorService.submit(this::consumeQueue);
    }

    private void recoverOrphanedProcessingItems() {
        if (redisTemplate == null) return;
        try {
            for (int i = 0; i < 100; i++) {
                Object recovered = redisTemplate.opsForList().rightPopAndLeftPush(PROCESSING_KEY, QUEUE_KEY);
                if (recovered == null) {
                    break;
                }
            }
        } catch (Exception e) {
            log.debug("No se pudieron recuperar elementos pendientes de {}: {}", PROCESSING_KEY, e.getMessage());
        }
    }

    private void consumeQueue() {
        while (running) {
            try {
                Object obj = redisTemplate.opsForList()
                        .rightPopAndLeftPush(QUEUE_KEY, PROCESSING_KEY, Duration.ofSeconds(10));
                if (obj == null) {
                    continue;
                }
                processPoppedObject(obj);
            } catch (Exception e) {
                if (running) {
                    log.error("Error en bucle de sincronización Redis. Esperando 5s.", e);
                    try {
                        Thread.sleep(5000);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }
    }

    public void processQueue() {
        try {
            Object obj = redisTemplate.opsForList().rightPopAndLeftPush(QUEUE_KEY, PROCESSING_KEY);
            if (obj != null) {
                processPoppedObject(obj);
            }
        } catch (Exception e) {
            log.error("Error al procesar cola offline de forma síncrona", e);
        }
    }

    private void processPoppedObject(Object obj) {
        try {
            if (obj instanceof SyncRequestDTO request) {
                processItem(request);
            }
        } finally {
            try {
                if (redisTemplate != null) {
                    redisTemplate.opsForList().remove(PROCESSING_KEY, 1, obj);
                }
            } catch (Exception ex) {
                log.debug("No se pudo limpiar elemento de {}: {}", PROCESSING_KEY, ex.getMessage());
            }
        }
    }

    public void processItem(SyncRequestDTO request) {
        if (request == null) return;

        // 1. Idempotencia por offlineId
        if (request.getOfflineId() != null && !request.getOfflineId().isBlank() && tramiteRepo != null) {
            try {
                if (tramiteRepo.existsByOfflineId(request.getOfflineId())) {
                    log.info("Trámite offline '{}' ya sincronizado previamente; omitiendo duplicado.", request.getOfflineId());
                    return;
                }
            } catch (Exception ignored) {}
        }

        // 2. Poblar TenantContext en el hilo daemon
        String tenantId = request.getTenantId();
        String clienteId = request.getClienteId();
        if ((tenantId == null || tenantId.isBlank()) && usuarioRepo != null && request.getUsuarioId() != null) {
            try {
                Usuario u = usuarioRepo.findById(request.getUsuarioId()).orElse(null);
                if (u != null) {
                    tenantId = u.getTenantId();
                    if (clienteId == null || clienteId.isBlank()) {
                        clienteId = u.getClienteId();
                    }
                }
            } catch (Exception ignored) {}
        }

        try {
            if (tenantId != null && !tenantId.isBlank()) {
                TenantContext.setCurrentTenant(tenantId);
            }
            if (request.getUsuarioId() != null) {
                TenantContext.setCurrentUserId(request.getUsuarioId());
            }
            if (clienteId != null && !clienteId.isBlank()) {
                TenantContext.setCurrentClienteId(clienteId);
            }

            if (request.getOfflineId() != null && !request.getOfflineId().isBlank() && tramiteRepo != null) {
                tramiteService.iniciarConOfflineId(
                        request.getPoliticaId(),
                        request.getUsuarioId(),
                        request.getClienteId(),
                        request.getDocumentoCliente(),
                        request.getClienteNombre(),
                        request.getOfflineId()
                );
            } else {
                tramiteService.iniciar(
                        request.getPoliticaId(),
                        request.getUsuarioId(),
                        request.getClienteId(),
                        request.getDocumentoCliente(),
                        request.getClienteNombre()
                );
            }
            log.info("Trámite offline sincronizado exitosamente (offlineId: {})", request.getOfflineId());
        } catch (BusinessRuleException | ResourceNotFoundException nonRetryable) {
            log.warn("Trámite offline no recuperable (offlineId={}): {}", request.getOfflineId(), nonRetryable.getMessage());
            persistDeadLetter(request, tenantId, nonRetryable.getMessage());
        } catch (Exception ex) {
            int nextRetry = request.getRetryCount() + 1;
            if (nextRetry <= MAX_RETRIES && redisTemplate != null) {
                try {
                    SyncRequestDTO retryRequest = new SyncRequestDTO();
                    retryRequest.setPoliticaId(request.getPoliticaId());
                    retryRequest.setUsuarioId(request.getUsuarioId());
                    retryRequest.setClienteId(request.getClienteId());
                    retryRequest.setDocumentoCliente(request.getDocumentoCliente());
                    retryRequest.setClienteNombre(request.getClienteNombre());
                    retryRequest.setOfflineId(request.getOfflineId());
                    retryRequest.setTenantId(request.getTenantId());
                    retryRequest.setRetryCount(nextRetry);
                    redisTemplate.opsForList().rightPush(QUEUE_KEY, retryRequest);
                    log.warn("Reencolando trámite offline '{}' intento {}/{}: {}",
                            request.getOfflineId(), nextRetry, MAX_RETRIES, ex.getMessage());
                    return;
                } catch (Exception pushEx) {
                    log.error("Error reencolando '{}': {}", request.getOfflineId(), pushEx.getMessage());
                }
            }
            persistDeadLetter(request, tenantId, ex.getMessage());
        } finally {
            TenantContext.clear();
        }
    }

    private void persistDeadLetter(SyncRequestDTO request, String tenantId, String errorMsg) {
        if (deadLetterRepo == null) return;
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("politicaId", request.getPoliticaId());
            payload.put("usuarioId", request.getUsuarioId());
            payload.put("clienteId", request.getClienteId());
            payload.put("documentoCliente", request.getDocumentoCliente());
            payload.put("clienteNombre", request.getClienteNombre());

            deadLetterRepo.save(SyncDeadLetter.builder()
                    .offlineId(request.getOfflineId())
                    .tenantId(tenantId)
                    .usuarioId(request.getUsuarioId())
                    .payload(payload)
                    .errorMessage(errorMsg != null ? errorMsg : "Error desconocido")
                    .retryCount(request.getRetryCount())
                    .failedAt(Instant.now())
                    .build());
        } catch (Exception e) {
            log.error("Error guardando SyncDeadLetter para '{}': {}", request.getOfflineId(), e.getMessage());
        }
    }

    @Override
    public void destroy() {
        log.info("Deteniendo worker de sincronización offline...");
        running = false;
        if (executorService != null) {
            executorService.shutdown();
            try {
                if (!executorService.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    executorService.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                executorService.shutdownNow();
            }
        }
    }
}
