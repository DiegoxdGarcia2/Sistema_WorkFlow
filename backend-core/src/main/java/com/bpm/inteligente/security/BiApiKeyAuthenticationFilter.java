package com.bpm.inteligente.security;

import com.bpm.inteligente.config.TenantContext;
import com.bpm.inteligente.domain.BiApiKey;
import com.bpm.inteligente.repository.BiApiKeyRepository;
import com.bpm.inteligente.util.FileMediaUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Autenticación dedicada para conectores externos Power BI / BI mediante header X-BI-Api-Key.
 * Solo aplica a /api/bi/v1/** cuando no hay JWT previo, otorga ROLE_BI_READER y fija TenantContext.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BiApiKeyAuthenticationFilter extends OncePerRequestFilter {

    public static final String HEADER_NAME = "X-BI-Api-Key";

    private final BiApiKeyRepository biApiKeyRepo;

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        String path = request.getServletPath();
        return path == null || !path.startsWith("/api/bi/v1/");
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {

        boolean populatedTenantByThisFilter = false;
        String rawKey = request.getHeader(HEADER_NAME);

        if (rawKey != null && !rawKey.isBlank()
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            try {
                String hash = FileMediaUtils.sha256Hex(rawKey.trim().getBytes(StandardCharsets.UTF_8));
                BiApiKey key = biApiKeyRepo.findByKeyHashAndActivoTrue(hash).orElse(null);

                if (key != null && (key.getExpiraEn() == null || key.getExpiraEn().isAfter(Instant.now()))) {
                    UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                            "bi-key:" + key.getId(),
                            null,
                            List.of(new SimpleGrantedAuthority("ROLE_BI_READER"))
                    );
                    authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                    SecurityContextHolder.getContext().setAuthentication(authToken);

                    TenantContext.setCurrentTenant(key.getTenantId());
                    TenantContext.setCurrentUserId("bi-key:" + key.getId());
                    populatedTenantByThisFilter = true;

                    try {
                        Instant now = Instant.now();
                        if (key.getUltimoUsoEn() == null
                                || Duration.between(key.getUltimoUsoEn(), now).toMinutes() >= 5) {
                            key.setUltimoUsoEn(now);
                            biApiKeyRepo.save(key);
                        }
                    } catch (Exception ex) {
                        log.debug("No se pudo actualizar ultimoUsoEn para BI Key {}: {}", key.getId(), ex.getMessage());
                    }
                }
            } catch (Exception e) {
                log.debug("Error validando X-BI-Api-Key: {}", e.getMessage());
            }
        }

        try {
            filterChain.doFilter(request, response);
        } finally {
            if (populatedTenantByThisFilter) {
                TenantContext.clear();
            }
        }
    }
}
