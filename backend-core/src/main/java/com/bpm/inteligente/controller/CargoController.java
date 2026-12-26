package com.bpm.inteligente.controller;

import com.bpm.inteligente.domain.Cargo;
import com.bpm.inteligente.repository.CargoRepository;
import com.bpm.inteligente.security.TenantAccessGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/cargos")
@RequiredArgsConstructor
public class CargoController {

    private final CargoRepository cargoRepo;

    @Autowired(required = false)
    private TenantAccessGuard tenantAccessGuard;

    @GetMapping("/tenant/{tenantId}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'FUNCIONARIO', 'DISENADOR')")
    public List<Cargo> listarPorTenant(@PathVariable String tenantId) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        return cargoRepo.findByTenantId(tenantId);
    }

    @PostMapping("/tenant/{tenantId}")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    @ResponseStatus(HttpStatus.CREATED)
    public Cargo crear(@PathVariable String tenantId, @RequestBody Cargo cargo) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        cargo.setId(UUID.randomUUID().toString());
        cargo.setTenantId(tenantId);
        return cargoRepo.save(cargo);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public Cargo actualizar(@PathVariable String id, @RequestBody Cargo cargo) {
        Cargo existing = cargoRepo.findById(id).orElseThrow();
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(existing.getTenantId());
        existing.setNombre(cargo.getNombre());
        existing.setDescripcion(cargo.getDescripcion());
        existing.setCodigo(cargo.getCodigo());
        existing.setSalarioBase(cargo.getSalarioBase());
        existing.setNivel(cargo.getNivel());
        existing.setAtributosExtra(cargo.getAtributosExtra());
        return cargoRepo.save(existing);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(@PathVariable String id) {
        Cargo existing = cargoRepo.findById(id).orElseThrow();
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(existing.getTenantId());
        cargoRepo.deleteById(id);
    }
}
