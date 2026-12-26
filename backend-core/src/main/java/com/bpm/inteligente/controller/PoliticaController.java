package com.bpm.inteligente.controller;

import com.bpm.inteligente.domain.PoliticaNegocio;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.dto.DomainMapper;
import com.bpm.inteligente.dto.PoliticaDTO;
import com.bpm.inteligente.security.TenantAccessGuard;
import com.bpm.inteligente.service.PoliticaNegocioService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/politicas")
@RequiredArgsConstructor
public class PoliticaController {

    private final PoliticaNegocioService politicaService;

    @Autowired(required = false)
    private TenantAccessGuard tenantAccessGuard;

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    @ResponseStatus(HttpStatus.CREATED)
    public PoliticaDTO crear(@Valid @RequestBody PoliticaDTO dto) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(dto.getTenantId());
        PoliticaNegocio creada = politicaService.crear(DomainMapper.toDomain(dto));
        return DomainMapper.toDTO(creada);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    public PoliticaDTO actualizar(@PathVariable String id, @Valid @RequestBody PoliticaDTO dto) {
        PoliticaNegocio existing = politicaService.buscarPorId(id);
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(existing.getTenantId());
        PoliticaNegocio actualizada = politicaService.actualizar(id, DomainMapper.toDomain(dto));
        return DomainMapper.toDTO(actualizada);
    }

    @PatchMapping("/{id}/activar")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    public PoliticaDTO activar(@PathVariable String id) {
        PoliticaNegocio existing = politicaService.buscarPorId(id);
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(existing.getTenantId());
        return DomainMapper.toDTO(politicaService.activar(id));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(@PathVariable String id,
                         @RequestParam(defaultValue = "false") boolean force,
                         @RequestHeader(value = "X-Confirm-Policy-Delete", required = false) String confirmHeader,
                         @AuthenticationPrincipal Usuario caller) {
        PoliticaNegocio existing = politicaService.buscarPorId(id);
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(existing.getTenantId());
        boolean isAdmin = caller != null && caller.getRol() == RolUsuario.ADMINISTRADOR;
        politicaService.eliminar(id, force, confirmHeader, isAdmin);
    }

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public PoliticaDTO buscarPorId(@PathVariable String id) {
        PoliticaNegocio p = politicaService.buscarPorId(id);
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(p.getTenantId());
        return DomainMapper.toDTO(p);
    }

    @GetMapping("/tenant/{tenantId}")
    @PreAuthorize("isAuthenticated()")
    public List<PoliticaDTO> listarPorTenant(@PathVariable String tenantId) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        return politicaService.listarPorTenant(tenantId).stream()
                .map(DomainMapper::toDTO)
                .toList();
    }

    @GetMapping("/tenant/{tenantId}/activas")
    @PreAuthorize("isAuthenticated()")
    public List<PoliticaDTO> listarActivasPorTenant(@PathVariable String tenantId) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        return politicaService.listarActivasPorTenant(tenantId).stream()
                .map(DomainMapper::toDTO)
                .toList();
    }

    @GetMapping("/tenant/{tenantId}/iniciables")
    @PreAuthorize("isAuthenticated()")
    public List<PoliticaDTO> listarIniciablesPorUsuario(
            @PathVariable String tenantId,
            @RequestParam String departamentoId,
            @RequestParam String rol) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        return politicaService.listarIniciablesPorUsuario(tenantId, departamentoId, rol).stream()
                .map(DomainMapper::toDTO)
                .toList();
    }
}
