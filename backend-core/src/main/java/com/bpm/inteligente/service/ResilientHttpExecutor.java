package com.bpm.inteligente.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Ejecutor HTTP resiliente ligero con Circuit Breaker por servicio (CLOSED / OPEN / HALF_OPEN)
 * y reintentos con backoff exponencial para fallos transitorios.
 */
@Slf4j
@Component
public class ResilientHttpExecutor implements HealthIndicator {

    private static final int FAILURE_THRESHOLD = 5;
    private static final Duration COOLDOWN = Duration.ofSeconds(30);
    private static final int MAX_ATTEMPTS = 3;

    public enum State { CLOSED, OPEN, HALF_OPEN }

    private static class BreakerState {
        State state = State.CLOSED;
        int consecutiveFailures = 0;
        Instant openedAt = Instant.EPOCH;
    }

    private final Map<String, BreakerState> breakers = new ConcurrentHashMap<>();

    public <T> T execute(String serviceName, Supplier<T> action) {
        return executeWithRetries(serviceName, action, MAX_ATTEMPTS);
    }

    public <T> T executeNoRetry(String serviceName, Supplier<T> action) {
        return executeWithRetries(serviceName, action, 1);
    }

    private <T> T executeWithRetries(String serviceName, Supplier<T> action, int maxAttempts) {
        BreakerState breaker = breakers.computeIfAbsent(serviceName, k -> new BreakerState());

        synchronized (breaker) {
            if (breaker.state == State.OPEN) {
                if (Instant.now().isAfter(breaker.openedAt.plus(COOLDOWN))) {
                    breaker.state = State.HALF_OPEN;
                    log.info("CircuitBreaker '{}' -> HALF_OPEN", serviceName);
                } else {
                    throw new IllegalStateException("CircuitBreaker abierto temporalmente para servicio: " + serviceName);
                }
            }
        }

        RuntimeException lastError = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                T result = action.get();
                onSuccess(serviceName, breaker);
                return result;
            } catch (RuntimeException ex) {
                lastError = ex;
                boolean transientErr = isTransient(ex);
                if (!transientErr || attempt >= maxAttempts) {
                    if (transientErr) {
                        onFailure(serviceName, breaker);
                    }
                    throw ex;
                }
                long delayMs = attempt == 1 ? 250L : 500L;
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw ex;
                }
            }
        }
        onFailure(serviceName, breaker);
        throw lastError != null ? lastError : new IllegalStateException("Error ejecutando llamada HTTP: " + serviceName);
    }

    private boolean isTransient(RuntimeException ex) {
        return ex instanceof ResourceAccessException
                || ex instanceof HttpServerErrorException
                || (ex.getCause() instanceof java.io.IOException);
    }

    private void onSuccess(String serviceName, BreakerState breaker) {
        synchronized (breaker) {
            if (breaker.state != State.CLOSED) {
                log.info("CircuitBreaker '{}' -> CLOSED", serviceName);
            }
            breaker.state = State.CLOSED;
            breaker.consecutiveFailures = 0;
        }
    }

    private void onFailure(String serviceName, BreakerState breaker) {
        synchronized (breaker) {
            breaker.consecutiveFailures++;
            if (breaker.state == State.HALF_OPEN || breaker.consecutiveFailures >= FAILURE_THRESHOLD) {
                breaker.state = State.OPEN;
                breaker.openedAt = Instant.now();
                log.warn("CircuitBreaker '{}' -> OPEN ({} fallos consecutivos)", serviceName, breaker.consecutiveFailures);
            }
        }
    }

    public State getState(String serviceName) {
        BreakerState b = breakers.get(serviceName);
        return b != null ? b.state : State.CLOSED;
    }

    @Override
    public Health health() {
        Health.Builder builder = Health.up();
        boolean anyOpen = false;
        for (Map.Entry<String, BreakerState> e : breakers.entrySet()) {
            builder.withDetail("circuit_" + e.getKey(), e.getValue().state.name());
            if (e.getValue().state == State.OPEN) {
                anyOpen = true;
            }
        }
        if (anyOpen) {
            builder.status("DEGRADED");
        }
        return builder.build();
    }
}
