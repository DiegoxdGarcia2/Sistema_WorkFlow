package com.bpm.inteligente.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Date;
import java.util.Objects;

/**
 * Emite y valida tokens HMAC-SHA256 efímeros (TTL 5 min) vinculados a una clave/archivo específico,
 * evitando exponer el JWT principal de sesión en query strings o etiquetas <video>/<a href>.
 */
@Service
public class SignedDownloadTokenService {

    private static final long TTL_MS = 5 * 60 * 1000L;

    @Value("${jwt.secret:bpm_inteligente_super_secret_key_1234567890_abcdef_9876543210}")
    private String jwtSecret;

    public String createToken(String targetKey, String tenantId) {
        Date now = new Date();
        Date exp = new Date(now.getTime() + TTL_MS);
        return Jwts.builder()
                .subject("dl-ticket")
                .claim("target", targetKey)
                .claim("tenantId", tenantId != null ? tenantId : "")
                .issuedAt(now)
                .expiration(exp)
                .signWith(getKey())
                .compact();
    }

    public boolean isValidForTarget(String token, String requestedTarget) {
        if (token == null || token.isBlank() || requestedTarget == null) {
            return false;
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(getKey())
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            String tokenTarget = claims.get("target", String.class);
            return "dl-ticket".equals(claims.getSubject()) && Objects.equals(tokenTarget, requestedTarget);
        } catch (Exception e) {
            return false;
        }
    }

    public String extractTenantId(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(getKey())
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            return claims.get("tenantId", String.class);
        } catch (Exception e) {
            return null;
        }
    }

    private SecretKey getKey() {
        byte[] raw = (jwtSecret + "|dl-ticket").getBytes(StandardCharsets.UTF_8);
        try {
            raw = MessageDigest.getInstance("SHA-256").digest(raw);
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo derivar clave HMAC para tickets de descarga", e);
        }
        return Keys.hmacShaKeyFor(raw);
    }
}
