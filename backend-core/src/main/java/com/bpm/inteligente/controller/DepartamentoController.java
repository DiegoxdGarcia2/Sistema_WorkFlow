package com.bpm.inteligente.controller;

import com.bpm.inteligente.domain.Departamento;
import com.bpm.inteligente.repository.DepartamentoRepository;
import com.bpm.inteligente.security.TenantAccessGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/departamentos")
@RequiredArgsConstructor
public class DepartamentoController {

    private final DepartamentoRepository deptoRepo;

    @Autowired(required = false)
    private TenantAccessGuard tenantAccessGuard;

    @GetMapping("/tenant/{tenantId}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'FUNCIONARIO', 'DISENADOR')")
    public List<Departamento> listarPorTenant(@PathVariable String tenantId) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        return deptoRepo.findByTenantId(tenantId);
    }

    @PostMapping("/tenant/{tenantId}")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    @ResponseStatus(HttpStatus.CREATED)
    public Departamento crear(@PathVariable String tenantId, @RequestBody Departamento depto) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        depto.setId(UUID.randomUUID().toString());
        depto.setTenantId(tenantId);
        return deptoRepo.save(depto);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public Departamento actualizar(@PathVariable String id, @RequestBody Departamento depto) {
        Departamento existing = deptoRepo.findById(id).orElseThrow();
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(existing.getTenantId());
        existing.setNombre(depto.getNombre());
        existing.setDescripcion(depto.getDescripcion());
        existing.setCodigo(depto.getCodigo());
        existing.setUbicacion(depto.getUbicacion());
        existing.setPresupuesto(depto.getPresupuesto());
        existing.setAtributosExtra(depto.getAtributosExtra());
        return deptoRepo.save(existing);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(@PathVariable String id) {
        Departamento existing = deptoRepo.findById(id).orElseThrow();
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(existing.getTenantId());
        deptoRepo.deleteById(id);
    }
}
