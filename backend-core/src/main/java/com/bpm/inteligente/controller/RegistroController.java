package com.bpm.inteligente.controller;

import com.bpm.inteligente.domain.Actividad;
import com.bpm.inteligente.domain.PoliticaNegocio;
import com.bpm.inteligente.domain.RegistroActividad;
import com.bpm.inteligente.domain.Tramite;
import com.bpm.inteligente.dto.CompletarTareaRequest;
import com.bpm.inteligente.dto.DomainMapper;
import com.bpm.inteligente.dto.RegistroActividadDTO;
import com.bpm.inteligente.repository.PoliticaNegocioRepository;
import com.bpm.inteligente.repository.TramiteRepository;
import com.bpm.inteligente.repository.UsuarioRepository;
import com.bpm.inteligente.security.TenantAccessGuard;
import com.bpm.inteligente.service.PoliticaNegocioService;
import com.bpm.inteligente.service.RegistroActividadService;
import com.bpm.inteligente.service.TramiteService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/registros")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
public class RegistroController {

    private final RegistroActividadService registroService;
    private final TramiteService tramiteService;
    private final PoliticaNegocioService politicaService;

    @Autowired(required = false)
    private TenantAccessGuard tenantAccessGuard;

    @Autowired(required = false)
    private TramiteRepository tramiteRepo;

    @Autowired(required = false)
    private PoliticaNegocioRepository politicaRepo;

    @Autowired(required = false)
    private UsuarioRepository usuarioRepo;

    @PatchMapping("/{id}/tomar")
    public RegistroActividadDTO tomarTarea(
            @PathVariable String id,
            @RequestParam String userId) {
        RegistroActividad registro = registroService.tomarTarea(id, userId);
        return toDTO(registro);
    }

    @PatchMapping("/completar")
    public RegistroActividadDTO completarTarea(@Valid @RequestBody CompletarTareaRequest request) {
        RegistroActividad registro = registroService.completarTarea(
                request.getRegistroId(),
                request.getEsquemaFormulario(),
                request.getDatosFormulario(),
                request.getArchivos(),
                request.getNotas(),
                request.getFirmaElectronicaDataUrl(),
                request.getFirmanteNombre());
        return toDTO(registro);
    }

    @GetMapping("/tramite/{tramiteId}")
    public List<RegistroActividadDTO> listarPorTramite(
            @PathVariable String tramiteId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            HttpServletResponse response) {
        Tramite tramite = tramiteService.buscarPorId(tramiteId);
        if (tenantAccessGuard != null && tramite != null) {
            tenantAccessGuard.requireTenantMatch(tramite.getTenantId());
        }
        return paginateAndMap(registroService.listarPorTramite(tramiteId), page, size, response);
    }

    @GetMapping("/pendientes/{userId}")
    public List<RegistroActividadDTO> bandejaPendientes(
            @PathVariable String userId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            HttpServletResponse response) {
        validarUsuarioTenant(userId);
        return paginateAndMap(registroService.bandejaPendientes(userId), page, size, response);
    }

    @GetMapping("/sin-asignar")
    public List<RegistroActividadDTO> tareasNoAsignadas(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            HttpServletResponse response) {
        return paginateAndMap(registroService.tareasNoAsignadas(), page, size, response);
    }

    @GetMapping("/bandeja-departamento/{deptoId}")
    public List<RegistroActividadDTO> bandejaPorDepartamento(
            @PathVariable String deptoId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            HttpServletResponse response) {
        List<RegistroActividad> registros = registroService.bandejaPorDepartamento(deptoId);
        validarRegistrosTenant(registros);
        return paginateAndMap(registros, page, size, response);
    }

    @GetMapping("/sin-asignar-departamento/{deptoId}")
    public List<RegistroActividadDTO> tareasNoAsignadasPorDepartamento(
            @PathVariable String deptoId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            HttpServletResponse response) {
        List<RegistroActividad> registros = registroService.tareasNoAsignadasPorDepartamento(deptoId);
        validarRegistrosTenant(registros);
        return paginateAndMap(registros, page, size, response);
    }

    @GetMapping("/historial/{userId}")
    public List<RegistroActividadDTO> historialPorUsuario(
            @PathVariable String userId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            HttpServletResponse response) {
        validarUsuarioTenant(userId);
        return paginateAndMap(registroService.historialPorUsuario(userId), page, size, response);
    }

    // ── Helpers de Tenant, Paginación y Mapeo en Lote (sin N+1) ─

    private void validarUsuarioTenant(String userId) {
        if (tenantAccessGuard == null || usuarioRepo == null || userId == null) return;
        usuarioRepo.findById(userId).ifPresent(u -> tenantAccessGuard.requireTenantMatch(u.getTenantId()));
    }

    private void validarRegistrosTenant(List<RegistroActividad> registros) {
        if (tenantAccessGuard == null || registros == null) return;
        for (RegistroActividad r : registros) {
            if (r.getTenantId() != null) {
                tenantAccessGuard.requireTenantMatch(r.getTenantId());
            }
        }
    }

    private List<RegistroActividadDTO> paginateAndMap(
            List<RegistroActividad> all,
            Integer page,
            Integer size,
            HttpServletResponse response) {
        List<RegistroActividad> slice = all;
        if (page != null || size != null) {
            int p = Math.max(0, page != null ? page : 0);
            int s = Math.max(1, Math.min(200, size != null ? size : 50));
            int total = all.size();
            int from = Math.min(p * s, total);
            int to = Math.min(from + s, total);
            if (response != null) {
                response.setHeader("X-Total-Count", String.valueOf(total));
                response.setHeader("X-Total-Pages", String.valueOf((int) Math.ceil(total / (double) s)));
                response.setHeader("X-Page", String.valueOf(p));
                response.setHeader("X-Page-Size", String.valueOf(s));
            }
            slice = all.subList(from, to);
        }
        return toDTOList(slice);
    }

    private List<RegistroActividadDTO> toDTOList(List<RegistroActividad> registros) {
        if (registros == null || registros.isEmpty()) return List.of();
        if (tramiteRepo == null || politicaRepo == null) {
            return registros.stream().map(this::toDTO).toList();
        }

        Set<String> tramiteIds = new HashSet<>();
        for (RegistroActividad r : registros) {
            if (r.getTramiteId() != null) tramiteIds.add(r.getTramiteId());
        }

        Map<String, Tramite> tramitesById = new HashMap<>();
        tramiteRepo.findAllById(tramiteIds).forEach(t -> tramitesById.put(t.getId(), t));

        Set<String> politicaIds = new HashSet<>();
        for (Tramite t : tramitesById.values()) {
            if (t.getPoliticaId() != null) politicaIds.add(t.getPoliticaId());
        }
        for (RegistroActividad r : registros) {
            if (r.getPoliticaId() != null) politicaIds.add(r.getPoliticaId());
        }

        Map<String, PoliticaNegocio> politicasById = new HashMap<>();
        politicaRepo.findAllById(politicaIds).forEach(p -> politicasById.put(p.getId(), p));

        List<RegistroActividadDTO> result = new ArrayList<>(registros.size());
        for (RegistroActividad registro : registros) {
            String actNombre = registro.getActividadNombre() != null ? registro.getActividadNombre() : "Actividad desconocida";
            String clienteNombre = null;
            String politicaId = registro.getPoliticaId();
            List<String> documentosRequeridos = null;
            boolean requiereFirma = false;

            Tramite tramite = tramitesById.get(registro.getTramiteId());
            if (tramite != null) {
                clienteNombre = tramite.getClienteNombre();
                if (politicaId == null) politicaId = tramite.getPoliticaId();
            }
            PoliticaNegocio politica = politicaId != null ? politicasById.get(politicaId) : null;
            if (politica != null && politica.getCalles() != null) {
                Actividad actObj = politica.getCalles().stream()
                        .filter(Objects::nonNull)
                        .flatMap(c -> c.getActividades() != null ? c.getActividades().stream() : java.util.stream.Stream.empty())
                        .filter(a -> a != null && Objects.equals(a.getId(), registro.getActividadId()))
                        .findFirst()
                        .orElse(null);
                if (actObj != null) {
                    actNombre = actObj.getNombre();
                    documentosRequeridos = actObj.getDocumentosRequeridos();
                    requiereFirma = actObj.isRequiereFirmaElectronica();
                }
            }
            result.add(DomainMapper.toDTO(registro, actNombre, clienteNombre, politicaId, documentosRequeridos, requiereFirma));
        }
        return result;
    }

    private RegistroActividadDTO toDTO(RegistroActividad registro) {
        String actNombre = "Actividad desconocida";
        String clienteNombre = null;
        String politicaId = null;
        List<String> documentosRequeridos = null;
        boolean requiereFirma = false;
        try {
            Tramite tramite = tramiteService.buscarPorId(registro.getTramiteId());
            if (tramite != null) {
                clienteNombre = tramite.getClienteNombre();
                politicaId = tramite.getPoliticaId();
                PoliticaNegocio politica = politicaService.buscarPorId(tramite.getPoliticaId());
                if (politica != null && politica.getCalles() != null) {
                    Actividad actObj = politica.getCalles().stream()
                            .flatMap(c -> c.getActividades().stream())
                            .filter(a -> a.getId().equals(registro.getActividadId()))
                            .findFirst()
                            .orElse(null);
                    if (actObj != null) {
                        actNombre = actObj.getNombre();
                        documentosRequeridos = actObj.getDocumentosRequeridos();
                        requiereFirma = actObj.isRequiereFirmaElectronica();
                    }
                }
            }
        } catch (Exception e) {
            // Silently fall back to defaults
        }
        return DomainMapper.toDTO(registro, actNombre, clienteNombre, politicaId, documentosRequeridos, requiereFirma);
    }
}
