package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.DocumentoVersionado;
import com.bpm.inteligente.domain.PoliticaNegocio;
import com.bpm.inteligente.domain.Tenant;
import com.bpm.inteligente.domain.Tramite;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.domain.enums.EstadoSuscripcion;
import com.bpm.inteligente.domain.enums.PlanSuscripcion;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.repository.DocumentoVersionadoRepository;
import com.bpm.inteligente.repository.PoliticaNegocioRepository;
import com.bpm.inteligente.repository.TenantRepository;
import com.bpm.inteligente.repository.TramiteRepository;
import com.bpm.inteligente.repository.UsuarioRepository;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Control transversal de cuotas SaaS y habilitación de funcionalidades por plan del Tenant.
 */
@Service
@RequiredArgsConstructor
public class SubscriptionQuotaService {

    private final TenantRepository tenantRepo;
    private final UsuarioRepository usuarioRepo;
    private final PoliticaNegocioRepository politicaRepo;
    private final TramiteRepository tramiteRepo;
    private final DocumentoVersionadoRepository documentoRepo;

    @Data
    @Builder
    public static class UsageSummary {
        private long usuariosUsados;
        private int usuariosLimite;
        private long politicasActivas;
        private int politicasLimite;
        private long tramitesMes;
        private int tramitesMesLimite;
        private long storageBytesUsados;
        private long storageBytesLimite;
    }

    public void validarCreacionUsuario(String tenantId) {
        Tenant tenant = buscarTenantOpcional(tenantId);
        if (tenant == null) return;
        validarSuscripcionOperativa(tenant);

        int limite = tenant.getLimiteUsuariosEfectivo();
        if (limite < 0) return;

        long usados = contarUsuariosInternosActivos(tenantId);
        if (usados >= limite) {
            throw new BusinessRuleException(String.format(
                    "Límite de usuarios internos alcanzado para el plan %s (%d/%d). Actualiza tu plan en Suscripción & Planes.",
                    tenant.getPlanEfectivo().getNombreComercial(), usados, limite));
        }
    }

    public void validarActivacionPolitica(String tenantId, String politicaNombreActual) {
        Tenant tenant = buscarTenantOpcional(tenantId);
        if (tenant == null) return;
        validarSuscripcionOperativa(tenant);

        int limite = tenant.getLimitePoliticasActivasEfectivo();
        if (limite < 0) return;

        // Las versiones nuevas del mismo nombre reemplazan a la versión activa previa
        List<PoliticaNegocio> activas = politicaRepo.findByTenantIdAndEstaActiva(tenantId, true);
        long activasDistintas = activas.stream()
                .filter(p -> politicaNombreActual == null || !p.getNombre().equalsIgnoreCase(politicaNombreActual))
                .count();

        if (activasDistintas >= limite) {
            throw new BusinessRuleException(String.format(
                    "Límite de políticas activas alcanzado para el plan %s (%d/%d). Actualiza tu plan para publicar más flujos.",
                    tenant.getPlanEfectivo().getNombreComercial(), activasDistintas, limite));
        }
    }

    public void validarInicioTramite(String tenantId) {
        Tenant tenant = buscarTenantOpcional(tenantId);
        if (tenant == null) return;
        validarSuscripcionOperativa(tenant);

        int limite = tenant.getLimiteTramitesMesEfectivo();
        if (limite < 0) return;

        long delMes = contarTramitesMesActual(tenantId);
        if (delMes >= limite) {
            throw new BusinessRuleException(String.format(
                    "Cuota mensual de trámites alcanzada para el plan %s (%d/%d). Mejora tu plan para continuar.",
                    tenant.getPlanEfectivo().getNombreComercial(), delMes, limite));
        }
    }

    public void validarSubidaStorage(String tenantId, long bytesNuevos) {
        Tenant tenant = buscarTenantOpcional(tenantId);
        if (tenant == null) return;
        validarSuscripcionOperativa(tenant);

        long limite = tenant.getLimiteStorageBytesEfectivo();
        if (limite < 0) return;

        long usados = calcularStorageUsadoBytes(tenantId);
        if (usados + Math.max(0L, bytesNuevos) > limite) {
            throw new BusinessRuleException(String.format(
                    "Límite de almacenamiento S3 excedido para el plan %s. Libera archivos o mejora tu plan.",
                    tenant.getPlanEfectivo().getNombreComercial()));
        }
    }

    public void validarFeature(String tenantId, String featureKey) {
        Tenant tenant = buscarTenantOpcional(tenantId);
        if (tenant == null) return;
        validarSuscripcionOperativa(tenant);

        PlanSuscripcion plan = tenant.getPlanEfectivo();
        if (!plan.tieneFeature(featureKey)) {
            throw new BusinessRuleException(String.format(
                    "La funcionalidad '%s' no está incluida en tu plan %s. Actualiza a un plan superior.",
                    featureKey, plan.getNombreComercial()));
        }
    }

    public UsageSummary obtenerResumenUso(String tenantId) {
        Tenant tenant = buscarTenantOpcional(tenantId);
        if (tenant == null) {
            return UsageSummary.builder().build();
        }
        return UsageSummary.builder()
                .usuariosUsados(contarUsuariosInternosActivos(tenantId))
                .usuariosLimite(tenant.getLimiteUsuariosEfectivo())
                .politicasActivas(politicaRepo.findByTenantIdAndEstaActiva(tenantId, true).size())
                .politicasLimite(tenant.getLimitePoliticasActivasEfectivo())
                .tramitesMes(contarTramitesMesActual(tenantId))
                .tramitesMesLimite(tenant.getLimiteTramitesMesEfectivo())
                .storageBytesUsados(calcularStorageUsadoBytes(tenantId))
                .storageBytesLimite(tenant.getLimiteStorageBytesEfectivo())
                .build();
    }

    private Tenant buscarTenantOpcional(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) return null;
        return tenantRepo.findById(tenantId).orElse(null);
    }

    private void validarSuscripcionOperativa(Tenant tenant) {
        EstadoSuscripcion estado = tenant.getEstadoSuscripcionEfectivo();
        if (estado == EstadoSuscripcion.CANCELED || estado == EstadoSuscripcion.UNPAID) {
            throw new BusinessRuleException(
                    "La suscripción de esta organización está " + estado.name() + ". Reactívala en Suscripción & Planes.");
        }
    }

    private long contarUsuariosInternosActivos(String tenantId) {
        List<Usuario> usuarios = usuarioRepo.findByTenantId(tenantId);
        if (usuarios == null) return 0;
        return usuarios.stream()
                .filter(u -> u.isActivo() && u.getRol() != RolUsuario.CLIENTE)
                .count();
    }

    private long contarTramitesMesActual(String tenantId) {
        Instant inicioMes = ZonedDateTime.now(ZoneOffset.UTC)
                .withDayOfMonth(1)
                .truncatedTo(ChronoUnit.DAYS)
                .toInstant();
        List<Tramite> tramites = tramiteRepo.findByTenantId(tenantId);
        if (tramites == null) return 0;
        return tramites.stream()
                .filter(t -> t.getIniciadoEn() == null || !t.getIniciadoEn().isBefore(inicioMes))
                .count();
    }

    private long calcularStorageUsadoBytes(String tenantId) {
        List<DocumentoVersionado> docs = documentoRepo.findByTenantIdAndEstado(tenantId, "ACTIVO");
        if (docs == null) return 0L;
        return docs.stream()
                .mapToLong(d -> d.getTamanoBytes() != null ? d.getTamanoBytes() : 0L)
                .sum();
    }
}
