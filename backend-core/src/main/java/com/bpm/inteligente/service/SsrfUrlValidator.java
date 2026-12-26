package com.bpm.inteligente.service;

import com.bpm.inteligente.exception.BusinessRuleException;
import org.springframework.stereotype.Service;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.util.Locale;
import java.util.Set;

/**
 * Validador anti-SSRF para URLs salientes (ej. nodos WEBHOOK).
 * Bloquea loopback, redes privadas RFC1918, link-local (169.254.169.254), CGNAT y ULA IPv6.
 */
@Service
public class SsrfUrlValidator {

    private static final Set<String> BLOCKED_HOSTS = Set.of(
            "localhost",
            "metadata.google.internal",
            "metadata",
            "169.254.169.254",
            "100.100.100.200",
            "0.0.0.0"
    );

    public URI validateExternalWebhookUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new BusinessRuleException("La URL del Webhook es obligatoria.");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (Exception e) {
            throw new BusinessRuleException("URL de Webhook inválida.");
        }

        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new BusinessRuleException("Solo se permiten esquemas http/https en Webhooks.");
        }

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new BusinessRuleException("Host de Webhook inválido.");
        }

        String normalizedHost = host.toLowerCase(Locale.ROOT);
        if (BLOCKED_HOSTS.contains(normalizedHost) || normalizedHost.endsWith(".local") || normalizedHost.endsWith(".internal")) {
            throw new BusinessRuleException("Destino Webhook bloqueado por política de seguridad (SSRF).");
        }

        try {
            InetAddress[] addresses = InetAddress.getAllByName(host);
            if (addresses == null || addresses.length == 0) {
                throw new BusinessRuleException("No se pudo resolver el host del Webhook.");
            }
            for (InetAddress addr : addresses) {
                if (isPrivateOrReserved(addr)) {
                    throw new BusinessRuleException("Destino Webhook en red privada o reservada bloqueado por seguridad (SSRF).");
                }
            }
        } catch (BusinessRuleException bre) {
            throw bre;
        } catch (Exception e) {
            throw new BusinessRuleException("No se pudo validar DNS del Webhook: " + e.getMessage());
        }

        return uri;
    }

    public boolean isPrivateOrReserved(InetAddress addr) {
        if (addr.isAnyLocalAddress()
                || addr.isLoopbackAddress()
                || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress()
                || addr.isMulticastAddress()) {
            return true;
        }
        if (addr instanceof Inet4Address) {
            byte[] b = addr.getAddress();
            int b0 = b[0] & 0xFF;
            int b1 = b[1] & 0xFF;
            // 100.64.0.0/10 (CGNAT)
            if (b0 == 100 && b1 >= 64 && b1 <= 127) {
                return true;
            }
            // 0.0.0.0/8
            if (b0 == 0) {
                return true;
            }
            // 169.254.0.0/16
            if (b0 == 169 && b1 == 254) {
                return true;
            }
        } else if (addr instanceof Inet6Address) {
            byte[] b = addr.getAddress();
            int first = b[0] & 0xFF;
            // fc00::/7 (Unique Local IPv6)
            if ((first & 0xFE) == 0xFC) {
                return true;
            }
        }
        return false;
    }
}
