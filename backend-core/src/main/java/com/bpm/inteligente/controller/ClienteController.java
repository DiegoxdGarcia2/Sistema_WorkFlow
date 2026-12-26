package com.bpm.inteligente.controller;

import com.bpm.inteligente.config.TenantContext;
import com.bpm.inteligente.domain.Cliente;
import com.bpm.inteligente.repository.ClienteRepository;
import com.bpm.inteligente.security.TenantAccessGuard;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/clientes")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR', 'FUNCIONARIO')")
public class ClienteController {

    private final ClienteRepository clienteRepo;

    @Autowired(required = false)
    private TenantAccessGuard tenantAccessGuard;

    @GetMapping("/tenant/{tenantId}")
    public List<Cliente> listarPorTenant(
            @PathVariable String tenantId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            HttpServletResponse response) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        List<Cliente> all = clienteRepo.findByTenantId(tenantId);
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
            return all.subList(from, to);
        }
        return all;
    }

    @GetMapping("/tenant/{tenantId}/buscar")
    public List<Cliente> buscar(@PathVariable String tenantId, @RequestParam String q) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        if (q == null || q.trim().isEmpty()) return clienteRepo.findByTenantId(tenantId);
        // Escapar caracteres especiales de regex para seguridad
        String escaped = q.trim().replaceAll("[^a-zA-Z0-9áéíóúñÁÉÍÓÚÑ @._-]", "");
        if (escaped.isEmpty()) return List.of();
        return clienteRepo.buscarPorTermino(tenantId, java.util.regex.Pattern.quote(escaped));
    }

    @PostMapping
    public ResponseEntity<Cliente> crear(@RequestBody Cliente cliente) {
        String currentTenant = TenantContext.getCurrentTenant();
        if (currentTenant != null && !currentTenant.isBlank()) {
            if (cliente.getTenantId() != null && !cliente.getTenantId().isBlank() && tenantAccessGuard != null) {
                tenantAccessGuard.requireTenantMatch(cliente.getTenantId());
            }
            cliente.setTenantId(currentTenant);
        }
        // Verificar duplicado por CI dentro del mismo tenant
        if (cliente.getCi() != null && !cliente.getCi().isEmpty()) {
            var existente = clienteRepo.findByTenantIdAndCi(cliente.getTenantId(), cliente.getCi());
            if (existente.isPresent()) {
                return ResponseEntity.badRequest().build();
            }
        }
        Cliente saved = clienteRepo.save(cliente);
        return ResponseEntity.ok(saved);
    }

    @PutMapping("/{id}")
    public ResponseEntity<Cliente> actualizar(@PathVariable String id, @RequestBody Cliente datos) {
        return clienteRepo.findById(id).map(existente -> {
            if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(existente.getTenantId());
            existente.setNombre(datos.getNombre());
            existente.setApellido(datos.getApellido());
            existente.setCi(datos.getCi());
            existente.setCorreo(datos.getCorreo());
            existente.setTelefono(datos.getTelefono());
            existente.setDireccion(datos.getDireccion());
            return ResponseEntity.ok(clienteRepo.save(existente));
        }).orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<Void> eliminar(@PathVariable String id) {
        Cliente existente = clienteRepo.findById(id).orElse(null);
        if (existente == null) return ResponseEntity.notFound().build();
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(existente.getTenantId());
        clienteRepo.deleteById(id);
        return ResponseEntity.noContent().build();
    }
}
