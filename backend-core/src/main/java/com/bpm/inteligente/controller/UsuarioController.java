package com.bpm.inteligente.controller;

import com.bpm.inteligente.config.TenantContext;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.dto.CrearUsuarioRequest;
import com.bpm.inteligente.dto.EditarUsuarioRequest;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.exception.ResourceNotFoundException;
import com.bpm.inteligente.repository.UsuarioRepository;
import com.bpm.inteligente.security.TenantAccessGuard;
import com.bpm.inteligente.service.AuditService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/usuarios")
@RequiredArgsConstructor
public class UsuarioController {

    private final UsuarioRepository usuarioRepo;
    private final AuditService auditService;
    private final PasswordEncoder passwordEncoder;
    private final com.bpm.inteligente.service.SubscriptionQuotaService quotaService;
    private final com.bpm.inteligente.repository.TenantRepository tenantRepo;
    private final com.bpm.inteligente.service.EmailNotificationService emailService;
    private final com.bpm.inteligente.service.NotificationService notificationService;

    @Autowired(required = false)
    private TenantAccessGuard tenantAccessGuard;

    @GetMapping("/tenant/{tenantId}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'FUNCIONARIO', 'DISENADOR')")
    public List<Usuario> listarPorTenant(
            @PathVariable String tenantId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            HttpServletResponse response) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        List<Usuario> all = usuarioRepo.findByTenantId(tenantId);
        if (page != null || size != null) {
            int p = Math.max(0, page != null ? page : 0);
            int s = Math.max(1, Math.min(200, size != null ? size : 50));
            int total = all.size();
            int from = Math.min(p * s, total);
            int to = Math.min(from + s, total);
            if (response != null) {
                response.setHeader("X-Total-Count", String.valueOf(total));
                response.setHeader("X-Total-Pages", String.valueOf((int) Math.ceil(total / (double) s)));
            }
            return all.subList(from, to);
        }
        return all;
    }

    @GetMapping("/tenant/{tenantId}/rol/{rol}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'FUNCIONARIO', 'DISENADOR')")
    public List<Usuario> listarPorTenantYRol(@PathVariable String tenantId, @PathVariable String rol) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        return usuarioRepo.findByTenantId(tenantId).stream()
                .filter(u -> u.getRol().name().equalsIgnoreCase(rol))
                .toList();
    }

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public Usuario buscarPorId(@PathVariable String id, @AuthenticationPrincipal Usuario caller) {
        Usuario target = usuarioRepo.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Usuario no encontrado: " + id));
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(target.getTenantId());
        if (caller != null && caller.getRol() == RolUsuario.CLIENTE && !caller.getId().equals(id)) {
            throw new AccessDeniedException("No tiene permiso para consultar otro usuario.");
        }
        return target;
    }

    @PostMapping("/tenant/{tenantId}")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    @ResponseStatus(HttpStatus.CREATED)
    public Usuario crearUsuario(@PathVariable String tenantId,
                                @Valid @RequestBody CrearUsuarioRequest req,
                                @AuthenticationPrincipal Usuario caller) {
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(tenantId);
        String adminId = caller != null ? caller.getId() : TenantContext.getCurrentUserId();
        if (usuarioRepo.existsByEmail(req.getEmail())) {
            throw new BusinessRuleException("El email '" + req.getEmail() + "' ya está registrado.");
        }
        quotaService.validarCreacionUsuario(tenantId);

        Usuario nuevo = usuarioRepo.save(Usuario.builder()
                .id(UUID.randomUUID().toString())
                .tenantId(tenantId)
                .nombre(req.getNombre())
                .apellido(req.getApellido())
                .email(req.getEmail())
                .password(passwordEncoder.encode(req.getPassword()))
                .telefono(req.getTelefono())
                .cargo(req.getCargo())
                .departamento(req.getDepartamento())
                .departamentoId(req.getDepartamentoId())
                .rol(req.getRol())
                .build());

        auditService.registrar(tenantId, adminId, "Admin",
                "CREAR_USUARIO", "Usuario", nuevo.getId(),
                "Creó usuario " + nuevo.getNombre() + " con rol " + nuevo.getRol());

        String tenantNombre = tenantRepo.findById(tenantId)
                .map(t -> t.getNombre())
                .orElse("SmartFlow BPM");
        emailService.enviarBienvenidaUsuarioInterno(nuevo, tenantNombre, req.getPassword());

        return nuevo;
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public Usuario editarUsuario(@PathVariable String id,
                                 @Valid @RequestBody EditarUsuarioRequest req,
                                 @AuthenticationPrincipal Usuario caller) {
        Usuario user = usuarioRepo.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Usuario no encontrado: " + id));
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(user.getTenantId());
        String adminId = caller != null ? caller.getId() : TenantContext.getCurrentUserId();

        if (req.getNombre() != null) user.setNombre(req.getNombre());
        if (req.getApellido() != null) user.setApellido(req.getApellido());
        if (req.getEmail() != null && !req.getEmail().equals(user.getEmail())) {
            if (usuarioRepo.existsByEmail(req.getEmail())) {
                throw new BusinessRuleException("El email '" + req.getEmail() + "' ya está en uso.");
            }
            user.setEmail(req.getEmail());
        }
        if (req.getTelefono() != null) user.setTelefono(req.getTelefono());
        if (req.getCargo() != null) user.setCargo(req.getCargo());
        if (req.getDepartamento() != null) user.setDepartamento(req.getDepartamento());
        if (req.getDepartamentoId() != null) user.setDepartamentoId(req.getDepartamentoId());
        if (req.getRol() != null) user.setRol(req.getRol());
        if (req.getActivo() != null) user.setActivo(req.getActivo());
        user.setActualizadoEn(Instant.now());

        Usuario guardado = usuarioRepo.save(user);

        auditService.registrar(user.getTenantId(), adminId, "Admin",
                "EDITAR_USUARIO", "Usuario", id,
                "Editó usuario " + guardado.getNombre());

        return guardado;
    }

    @PatchMapping("/{id}/toggle-activo")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public Usuario toggleActivo(@PathVariable String id,
                                @AuthenticationPrincipal Usuario caller) {
        Usuario user = usuarioRepo.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Usuario no encontrado: " + id));
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(user.getTenantId());
        String adminId = caller != null ? caller.getId() : TenantContext.getCurrentUserId();
        user.setActivo(!user.isActivo());
        user.setActualizadoEn(Instant.now());
        Usuario guardado = usuarioRepo.save(user);

        auditService.registrar(user.getTenantId(), adminId, "Admin",
                user.isActivo() ? "ACTIVAR_USUARIO" : "SUSPENDER_USUARIO",
                "Usuario", id, (user.isActivo() ? "Activó" : "Suspendió") + " a " + user.getNombre());

        return guardado;
    }

    @PutMapping("/{id}/fcm-token")
    @PreAuthorize("isAuthenticated()")
    public void registrarFcmToken(@PathVariable String id,
                                  @RequestBody java.util.Map<String, String> payload,
                                  @AuthenticationPrincipal Usuario caller) {
        Usuario user = usuarioRepo.findById(id)
                .orElseThrow(() -> new com.bpm.inteligente.exception.ResourceNotFoundException("Usuario no encontrado: " + id));
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(user.getTenantId());
        if (caller != null && caller.getRol() != RolUsuario.ADMINISTRADOR && !caller.getId().equals(id)) {
            throw new AccessDeniedException("Solo puedes actualizar tu propio token FCM.");
        }
        String token = payload.get("token");
        user.setFcmToken(token);
        usuarioRepo.save(user);
    }

    @PostMapping("/{id}/test-push")
    @PreAuthorize("isAuthenticated()")
    public java.util.Map<String, Object> simularNotificacionPush(
            @PathVariable String id,
            @RequestBody(required = false) java.util.Map<String, Object> payload,
            @AuthenticationPrincipal Usuario caller) {
        Usuario user = usuarioRepo.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Usuario no encontrado: " + id));
        if (tenantAccessGuard != null) tenantAccessGuard.requireTenantMatch(user.getTenantId());
        if (caller != null && caller.getRol() != RolUsuario.ADMINISTRADOR && !caller.getId().equals(id)) {
            throw new AccessDeniedException("No tiene permiso para simular push en otro usuario.");
        }

        java.util.Map<String, Object> body = payload != null ? payload : java.util.Map.of();
        String tipo = body.get("type") != null ? body.get("type").toString() : "TRAMITE_PASO_ACTUALIZADO";
        String titulo = body.get("title") != null ? body.get("title").toString() : "Simulacro Push · SmartFlow";
        String mensaje = body.get("message") != null
                ? body.get("message").toString()
                : "Tu trámite avanzó a la siguiente etapa y está listo para revisión.";
        String tramiteId = body.get("tramiteId") != null ? body.get("tramiteId").toString() : "";

        int delaySeconds = 0;
        Object rawDelay = body.get("delaySeconds");
        if (rawDelay instanceof Number n) {
            delaySeconds = n.intValue();
        } else if (rawDelay != null) {
            try {
                delaySeconds = Integer.parseInt(rawDelay.toString().trim());
            } catch (NumberFormatException ignored) {}
        }
        delaySeconds = Math.max(0, Math.min(delaySeconds, 15));

        if (delaySeconds > 0) {
            final int waitSec = delaySeconds;
            java.util.concurrent.CompletableFuture.runAsync(
                    () -> notificationService.enviarNotificacionSimulacro(user, tipo, tramiteId, titulo, mensaje),
                    java.util.concurrent.CompletableFuture.delayedExecutor(waitSec, java.util.concurrent.TimeUnit.SECONDS)
            );
            java.util.Map<String, Object> scheduled = new java.util.HashMap<>();
            scheduled.put("success", true);
            scheduled.put("scheduled", true);
            scheduled.put("delaySeconds", delaySeconds);
            scheduled.put("firebaseInitialized", notificationService.isFirebaseReady());
            scheduled.put("fcmTokenRegistered", user.getFcmToken() != null && !user.getFcmToken().isBlank());
            scheduled.put("type", tipo);
            scheduled.put("title", titulo);
            scheduled.put("message", mensaje);
            scheduled.put("tramiteId", tramiteId);
            return scheduled;
        }

        return notificationService.enviarNotificacionSimulacro(user, tipo, tramiteId, titulo, mensaje);
    }
}
