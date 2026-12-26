package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.PoliticaNegocio;
import com.bpm.inteligente.domain.Tenant;
import com.bpm.inteligente.domain.Tramite;
import com.bpm.inteligente.repository.ClienteRepository;
import com.bpm.inteligente.repository.PoliticaNegocioRepository;
import com.bpm.inteligente.repository.TenantRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Genera rutas S3 legibles con nombres reales en lugar de UUIDs.
 * Estructura:
 * tenants/{NombreTenant}/clientes/{NombreCliente}/politicas/{NombrePolitica}/tramites/{CodigoTramite}/archivo.pdf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class S3KeyBuilderService {

    private final TenantRepository tenantRepository;
    private final ClienteRepository clienteRepository;
    private final PoliticaNegocioRepository politicaRepository;

    /**
     * Construye una key S3 legible para un trámite dado.
     * Ejemplo:
     * tenants/CRE/clientes/Diego_Garcia/politicas/Instalacion_Medidor/tramites/CRE-MED-001/v1_archivo.pdf
     */
    public String buildKey(Tramite tramite, String filename) {
        String tenantName = resolvetenantName(tramite.getTenantId());
        String clienteName = resolveClienteName(tramite);
        String politicaName = resolvePoliticaName(tramite.getPoliticaId());
        String tramiteLabel = resolveTramiteLabel(tramite);

        return String.format("tenants/%s/clientes/%s/politicas/%s/tramites/%s/%s",
                sanitize(tenantName), sanitize(clienteName), sanitize(politicaName), sanitize(tramiteLabel), sanitizeFilename(filename));
    }

    /**
     * Construye una key S3 legible para documentos generales del repositorio (sin
     * trámite asociado).
     */
    public String buildGeneralKey(String tenantId, String folder, String filename) {
        String tenantName = resolvetenantName(tenantId);
        String safeFolder = (folder != null && !folder.isBlank()) ? sanitize(folder) : "general";
        return String.format("tenants/%s/repositorio/%s/%s",
                sanitize(tenantName), safeFolder, sanitizeFilename(filename));
    }

    /**
     * Verifica si una clave S3 sigue la jerarquía organizada legible (sin UUIDs crudos ni rutas planas).
     */
    public boolean isCanonicalHumanKey(String key) {
        if (key == null || key.isBlank() || !key.startsWith("tenants/")) {
            return false;
        }
        if (key.matches("^tenants/[0-9a-fA-F-]{36}/.*")) {
            return false;
        }
        if (key.contains("/client-cre-") || key.contains("/prerrequisitos_temporales/")) {
            return false;
        }
        return true;
    }

    /**
     * Resuelve el prefijo S3 canónico del tenant: tenants/{NombreTenantSanitizado}/.
     */
    public String resolveTenantPrefix(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return null;
        }
        String tenantName = resolvetenantName(tenantId);
        return "tenants/" + sanitize(tenantName) + "/";
    }

    /**
     * Verifica que una clave S3 cruda pertenezca estrictamente al prefijo del tenant indicado.
     */
    public boolean isKeyOwnedByTenant(String key, String tenantId) {
        if (key == null || key.isBlank() || tenantId == null || tenantId.isBlank()) {
            return false;
        }
        String normalized = key.replace('\\', '/').replaceAll("^/+", "");
        if (normalized.contains("..") || normalized.contains("\0")) {
            return false;
        }
        String canonicalPrefix = resolveTenantPrefix(tenantId);
        if (canonicalPrefix != null && normalized.startsWith(canonicalPrefix)) {
            return true;
        }
        String idSanitizedPrefix = "tenants/" + sanitize(tenantId) + "/";
        if (normalized.startsWith(idSanitizedPrefix)) {
            return true;
        }
        String rawIdPrefix = "tenants/" + tenantId.trim() + "/";
        return normalized.startsWith(rawIdPrefix);
    }

    private String resolvetenantName(String tenantId) {
        if (tenantId == null || tenantId.isEmpty())
            return "sin-tenant";
        try {
            return tenantRepository.findById(tenantId)
                    .map(Tenant::getNombre)
                    .orElse(tenantId);
        } catch (Exception e) {
            log.warn("No se pudo resolver nombre de tenant {}: {}", tenantId, e.getMessage());
            return tenantId;
        }
    }

    private String resolveClienteName(Tramite tramite) {
        String clienteId = tramite.getClienteId();
        if (clienteId != null && !clienteId.isEmpty()) {
            try {
                String resolved = clienteRepository.findById(clienteId)
                        .map(c -> {
                            String nombre = c.getNombre() != null ? c.getNombre() : "";
                            String apellido = c.getApellido() != null ? c.getApellido() : "";
                            return (nombre + " " + apellido).trim();
                        })
                        .orElse("");
                if (!resolved.isEmpty()) {
                    return resolved;
                }
            } catch (Exception e) {
                log.warn("No se pudo resolver nombre de cliente {}: {}", clienteId, e.getMessage());
            }
        }
        if (tramite.getClienteNombre() != null && !tramite.getClienteNombre().isBlank()) {
            return tramite.getClienteNombre().trim();
        }
        return (clienteId != null && !clienteId.isBlank()) ? clienteId : "sin-cliente";
    }

    private String sanitizeFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return "archivo";
        }
        return filename.trim()
                .replaceAll("[\\\\/:*?\"<>|#%&{}\\[\\]@!$^`~]", "_")
                .replaceAll("\\s+", " ");
    }

    private String resolvePoliticaName(String politicaId) {
        if (politicaId == null || politicaId.isEmpty())
            return "sin-politica";
        try {
            return politicaRepository.findById(politicaId)
                    .map(PoliticaNegocio::getNombre)
                    .orElse(politicaId);
        } catch (Exception e) {
            log.warn("No se pudo resolver nombre de politica {}: {}", politicaId, e.getMessage());
            return politicaId;
        }
    }

    private String resolveTramiteLabel(Tramite tramite) {
        // Preferir código de seguimiento (ej: CRE-MED-001), luego clienteNombre + id
        if (tramite.getCodigoSeguimiento() != null && !tramite.getCodigoSeguimiento().isEmpty()) {
            return tramite.getCodigoSeguimiento();
        }
        return tramite.getId();
    }

    /**
     * Limpia caracteres no permitidos en rutas S3 para mantener nombres legibles y
     * seguros.
     * Reemplaza caracteres especiales con guiones bajos, mantiene acentos y
     * espacios como guiones bajos.
     */
    private String sanitize(String name) {
        if (name == null || name.isEmpty())
            return "desconocido";
        // Reemplazar caracteres no seguros para S3 keys
        return name.trim()
                .replaceAll("[\\\\/:*?\"<>|#%&{}\\[\\]@!$^+`~=]", "_") // Caracteres no permitidos
                .replaceAll("\\s+", "_") // Espacios → guiones bajos
                .replaceAll("_+", "_") // Múltiples guiones bajos → uno solo
                .replaceAll("^_|_$", ""); // Quitar guiones bajos al inicio/final
    }
}
