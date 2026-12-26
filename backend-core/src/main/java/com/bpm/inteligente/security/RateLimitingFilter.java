package com.bpm.inteligente.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Filtro de limitación de tasa (Rate Limiting) con ventana fija de 1 minuto.
 * Usa Redis INCR/EXPIRE cuando está disponible y respaldo en memoria por réplica.
 */
@Slf4j
@Component
public class RateLimitingFilter extends OncePerRequestFilter {

    @Autowired(required = false)
    private StringRedisTemplate stringRedisTemplate;

    private static final class WindowCounter {
        volatile long windowEpochMin;
        final AtomicInteger count = new AtomicInteger(0);
    }

    private final ConcurrentHashMap<String, WindowCounter> localCounters = new ConcurrentHashMap<>();

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String path = request.getServletPath();
        if (path == null || "OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        return path.startsWith("/actuator/health") || path.startsWith("/ws-bpm");
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {

        String path = request.getServletPath();
        int limit = resolveLimit(path);
        if (limit <= 0) {
            filterChain.doFilter(request, response);
            return;
        }

        String bucketKey = resolveBucketKey(request, path);
        long currentCount = incrementAndGet(bucketKey);

        if (currentCount > limit) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader("Retry-After", "60");
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"status\":429,\"error\":\"Too Many Requests\",\"message\":\"Límite de solicitudes excedido. Intenta en 60 segundos.\"}");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private int resolveLimit(String path) {
        if (path.startsWith("/api/auth/")) {
            return 15;
        }
        if (path.startsWith("/api/tramites/tracking") || path.startsWith("/api/tramites/verify-document")) {
            return 30;
        }
        if (path.startsWith("/api/bi/v1/fact/") || path.startsWith("/api/bi/v1/dim/")
                || path.startsWith("/api/bi/v1/kpis/") || path.equals("/api/bi/v1/schema")
                || path.startsWith("/api/bi/v1/datasets/")) {
            return 60;
        }
        if (path.startsWith("/api/ai-proxy/") || path.startsWith("/api/asistente/")
                || path.startsWith("/api/ml/") || path.startsWith("/api/bi/v1/nlp/")
                || path.startsWith("/api/chatbot/")) {
            return 30;
        }
        return 0;
    }

    private String resolveBucketKey(HttpServletRequest req, String path) {
        String apiKey = path.startsWith("/api/bi/v1/") ? req.getHeader("X-BI-Api-Key") : null;
        String xff = req.getHeader("X-Forwarded-For");
        String ip = null;
        if (xff != null && !xff.isBlank()) {
            String[] parts = xff.split(",");
            for (int i = parts.length - 1; i >= 0; i--) {
                String candidate = parts[i].trim();
                if (!candidate.isEmpty()) {
                    ip = candidate;
                    break;
                }
            }
        }
        if (ip == null || ip.isBlank()) {
            ip = req.getRemoteAddr() != null ? req.getRemoteAddr() : "unknown";
        }
        String category;
        if (path.startsWith("/api/auth/")) category = "auth";
        else if (path.startsWith("/api/bi/v1/datasets/")) category = "bi-ds";
        else if (path.startsWith("/api/tramites/")) category = "pub-track";
        else if (path.startsWith("/api/chatbot/")) category = "chatbot";
        else category = "ai";

        String subject = (apiKey != null && apiKey.length() >= 10)
                ? "key:" + apiKey.substring(0, 10)
                : "ip:" + ip;
        long minute = System.currentTimeMillis() / 60000L;
        return "rl:" + category + ":" + subject + ":" + minute;
    }

    private long incrementAndGet(String key) {
        if (stringRedisTemplate != null) {
            try {
                Long val = stringRedisTemplate.opsForValue().increment(key);
                if (val != null) {
                    if (val == 1L) {
                        stringRedisTemplate.expire(key, Duration.ofSeconds(65));
                    }
                    return val;
                }
            } catch (Exception ignored) {}
        }

        long minute = System.currentTimeMillis() / 60000L;
        if (localCounters.size() > 5000) {
            localCounters.entrySet().removeIf(e -> e.getValue().windowEpochMin < minute);
        }
        WindowCounter counter = localCounters.computeIfAbsent(key, k -> {
            WindowCounter wc = new WindowCounter();
            wc.windowEpochMin = minute;
            return wc;
        });
        if (counter.windowEpochMin != minute) {
            counter.windowEpochMin = minute;
            counter.count.set(0);
        }
        return counter.count.incrementAndGet();
    }
}
