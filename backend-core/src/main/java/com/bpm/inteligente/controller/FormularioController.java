package com.bpm.inteligente.controller;

import com.bpm.inteligente.domain.FormularioTemplate;
import com.bpm.inteligente.security.TenantAccessGuard;
import com.bpm.inteligente.service.FormularioService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/formularios")
@RequiredArgsConstructor
public class FormularioController {

    private final FormularioService service;

    @Autowired(required = false)
    private TenantAccessGuard tenantAccessGuard;

    @GetMapping("/tenant/{tenantId}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public List<FormularioTemplate> listar(@PathVariable String tenantId) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        return service.listarPorTenant(tenantId);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
    public FormularioTemplate buscar(@PathVariable String id) {
        FormularioTemplate ft = service.buscarPorId(id);
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(ft.getTenantId());
        return ft;
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    public FormularioTemplate crear(@RequestBody FormularioTemplate template) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(template.getTenantId());
        return service.crear(template);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    public FormularioTemplate actualizar(@PathVariable String id, @RequestBody FormularioTemplate template) {
        FormularioTemplate existing = service.buscarPorId(id);
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(existing.getTenantId());
        return service.actualizar(id, template);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
    public void eliminar(@PathVariable String id) {
        FormularioTemplate existing = service.buscarPorId(id);
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(existing.getTenantId());
        service.eliminar(id);
    }
}
