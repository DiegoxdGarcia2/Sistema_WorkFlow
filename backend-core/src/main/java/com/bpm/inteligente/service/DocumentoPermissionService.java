package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.DocumentoVersionado;
import com.bpm.inteligente.domain.PermisoDocumento;
import com.bpm.inteligente.domain.Tramite;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.repository.TramiteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Servicio centralizado de autorización documental por documento y tenant.
 * Evalúa reglas explícitas (USER > DEPARTMENT > ROLE) respetando aislamiento multi-tenant
 * y el rol ADMINISTRADOR.
 */
@Service
@RequiredArgsConstructor
public class DocumentoPermissionService {

    private final TramiteRepository tramiteRepo;

    public boolean hasPermission(DocumentoVersionado doc, Usuario usuario, String requiredLevel) {
        if (doc == null || usuario == null) {
            return false;
        }
        // Aislamiento estricto multi-tenant
        if (!Objects.equals(doc.getTenantId(), usuario.getTenantId())) {
            return false;
        }
        // ADMINISTRADOR tiene control total dentro de su tenant
        if (usuario.getRol() == RolUsuario.ADMINISTRADOR) {
            return true;
        }

        int requiredWeight = getWeight(requiredLevel);

        // Si el usuario es cliente, nunca puede editar ni ver documentos fuera de sus propios trámites
        if (usuario.getRol() == RolUsuario.CLIENTE) {
            if (requiredWeight > getWeight("READ")) {
                return false;
            }
            if (doc.getTramiteId() == null) {
                return false;
            }
            return tramiteRepo.findById(doc.getTramiteId())
                    .map(t -> Objects.equals(t.getClienteId(), usuario.getClienteId())
                            && !"CONFIDENCIAL".equalsIgnoreCase(doc.getClasificacion()))
                    .orElse(false);
        }

        // Evaluar ACL explícita si existe (especificidad: USER > DEPARTMENT > ROLE)
        List<PermisoDocumento> permisos = doc.getPermisos();
        if (permisos != null && !permisos.isEmpty()) {
            Integer userWeight = findMaxMatchingWeight(permisos, "USER", usuario.getId());
            if (userWeight != null) {
                return userWeight >= requiredWeight;
            }

            if (usuario.getDepartamentoId() != null && !usuario.getDepartamentoId().isBlank()) {
                Integer deptWeight = findMaxMatchingWeight(permisos, "DEPARTMENT", usuario.getDepartamentoId());
                if (deptWeight != null) {
                    return deptWeight >= requiredWeight;
                }
            }

            String roleName = usuario.getRol() != null ? usuario.getRol().name() : "";
            Integer roleWeight = findMaxMatchingWeight(permisos, "ROLE", roleName);
            if (roleWeight != null) {
                return roleWeight >= requiredWeight;
            }

            // Si es el creador original y aún no está en la lista explícita, mantiene acceso
            if (Objects.equals(doc.getCreadoPorUsuarioId(), usuario.getId())) {
                return true;
            }
            return false;
        }

        // Reglas por defecto cuando aún no se configuró una ACL explícita
        String clasificacion = doc.getClasificacion() != null ? doc.getClasificacion().toUpperCase() : "GENERAL";
        if ("CONTRATO".equals(clasificacion) || "CONFIDENCIAL".equals(clasificacion)) {
            if (Objects.equals(doc.getCreadoPorUsuarioId(), usuario.getId())) {
                return true;
            }
            return usuario.getDepartamentoId() != null
                    && Objects.equals(usuario.getDepartamentoId(), doc.getDepartamentoOrigenId());
        }

        // Documentos GENERAL sin ACL explícita: lectura y edición colaborativa para funcionarios/diseñadores del tenant
        return usuario.getRol() == RolUsuario.FUNCIONARIO || usuario.getRol() == RolUsuario.DISENADOR;
    }

    /** Devuelve el nivel efectivo más alto del usuario sobre el documento (ADMIN, WRITE, READ, NONE). */
    public String getEffectiveLevel(DocumentoVersionado doc, Usuario usuario) {
        if (hasPermission(doc, usuario, "ADMIN")) return "ADMIN";
        if (hasPermission(doc, usuario, "WRITE")) return "WRITE";
        if (hasPermission(doc, usuario, "READ")) return "READ";
        return "NONE";
    }

    /** Inicializa permisos por defecto para nuevos documentos colaborativos de Office. */
    public List<PermisoDocumento> buildDefaultPermissions(Usuario creador, String clasificacion) {
        List<PermisoDocumento> defaults = new ArrayList<>();
        if (creador != null) {
            defaults.add(PermisoDocumento.builder()
                    .sujetoId(creador.getId())
                    .tipoSujeto("USER")
                    .nivel("ADMIN")
                    .build());

            if (creador.getDepartamentoId() != null && !creador.getDepartamentoId().isBlank()) {
                defaults.add(PermisoDocumento.builder()
                        .sujetoId(creador.getDepartamentoId())
                        .tipoSujeto("DEPARTMENT")
                        .nivel("WRITE")
                        .build());
            }
        }
        if (!"CONTRATO".equalsIgnoreCase(clasificacion) && !"CONFIDENCIAL".equalsIgnoreCase(clasificacion)) {
            defaults.add(PermisoDocumento.builder()
                    .sujetoId("FUNCIONARIO")
                    .tipoSujeto("ROLE")
                    .nivel("WRITE")
                    .build());
            defaults.add(PermisoDocumento.builder()
                    .sujetoId("DISENADOR")
                    .tipoSujeto("ROLE")
                    .nivel("WRITE")
                    .build());
        }
        return defaults;
    }

    /** Verifica si el cliente es dueño del trámite para permitir lectura en Portal Cliente. */
    public boolean isTramiteOwner(Tramite tramite, Usuario usuario) {
        if (tramite == null || usuario == null) return false;
        return Objects.equals(tramite.getTenantId(), usuario.getTenantId())
                && Objects.equals(tramite.getClienteId(), usuario.getClienteId());
    }

    private Integer findMaxMatchingWeight(List<PermisoDocumento> permisos, String tipoSujeto, String sujetoId) {
        Integer max = null;
        for (PermisoDocumento p : permisos) {
            if (p != null && tipoSujeto.equalsIgnoreCase(p.getTipoSujeto())
                    && Objects.equals(sujetoId, p.getSujetoId())) {
                int w = getWeight(p.getNivel());
                if (max == null || w > max) {
                    max = w;
                }
            }
        }
        return max;
    }

    public int getWeight(String nivel) {
        if (nivel == null) return 0;
        return switch (nivel.toUpperCase()) {
            case "ADMIN" -> 3;
            case "WRITE" -> 2;
            case "READ" -> 1;
            default -> 0;
        };
    }
}
