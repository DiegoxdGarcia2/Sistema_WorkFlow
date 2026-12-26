package com.bpm.inteligente.controller;

import com.bpm.inteligente.domain.Proyecto;
import com.bpm.inteligente.security.TenantAccessGuard;
import com.bpm.inteligente.service.ProyectoService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/proyectos")
@RequiredArgsConstructor
public class ProyectoController {

    private final ProyectoService proyectoService;

    @Autowired(required = false)
    private TenantAccessGuard tenantAccessGuard;

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    @ResponseStatus(HttpStatus.CREATED)
    public Proyecto crear(@RequestBody Proyecto proyecto) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(proyecto.getTenantId());
        return proyectoService.crear(proyecto);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    public Proyecto actualizar(@PathVariable String id, @RequestBody Proyecto proyecto) {
        Proyecto existing = proyectoService.buscarPorId(id);
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(existing.getTenantId());
        return proyectoService.actualizar(id, proyecto);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(@PathVariable String id) {
        Proyecto existing = proyectoService.buscarPorId(id);
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(existing.getTenantId());
        proyectoService.eliminar(id);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public Proyecto buscarPorId(@PathVariable String id) {
        Proyecto p = proyectoService.buscarPorId(id);
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(p.getTenantId());
        return p;
    }

    @GetMapping("/tenant/{tenantId}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public List<Proyecto> listarPorTenant(@PathVariable String tenantId) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        return proyectoService.listarPorTenant(tenantId);
    }
}
