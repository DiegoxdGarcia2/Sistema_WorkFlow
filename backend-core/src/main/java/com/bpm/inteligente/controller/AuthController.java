package com.bpm.inteligente.controller;

import com.bpm.inteligente.config.JwtService;
import com.bpm.inteligente.domain.Tenant;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.dto.*;
import com.bpm.inteligente.exception.BusinessRuleException;
import com.bpm.inteligente.repository.ClienteRepository;
import com.bpm.inteligente.repository.TenantRepository;
import com.bpm.inteligente.repository.UsuarioRepository;
import com.bpm.inteligente.service.AuditService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/**
 * Controlador de autenticación con JWT.
 * Endpoints públicos (no requieren token):
 *   - POST /api/auth/login
 *   - POST /api/auth/registro-empresa
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@CrossOrigin(origins = "*", allowedHeaders = "*")
public class AuthController {

    private final UsuarioRepository usuarioRepo;
    private final ClienteRepository clienteRepo;
    private final TenantRepository tenantRepo;
    private final AuditService auditService;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final PasswordEncoder passwordEncoder;
    private final com.bpm.inteligente.service.EmailNotificationService emailService;
    private final com.bpm.inteligente.repository.TramiteRepository tramiteRepo;
    private final com.bpm.inteligente.repository.RegistroActividadRepository registroRepo;

    /**
     * Registro de cliente. Vincula un Cliente existente con un nuevo Usuario.
     */
    @PostMapping("/registro-cliente")
    @ResponseStatus(HttpStatus.CREATED)
    public UsuarioDTO registroCliente(@Valid @RequestBody RegistroClienteRequest request) {
        if (usuarioRepo.existsByEmail(request.getEmail())) {
            throw new BusinessRuleException("El email '" + request.getEmail() + "' ya está registrado.");
        }

        // Buscar el cliente por CI y Email para verificar identidad
        var cliente = clienteRepo.findByCorreo(request.getEmail())
                .filter(c -> c.getCi().equals(request.getCi()))
                .orElseThrow(() -> new BusinessRuleException("No se encontró un cliente registrado con esos datos. Contacte a la institución para que registren sus datos primero."));

        Usuario user = usuarioRepo.save(Usuario.builder()
                .id(UUID.randomUUID().toString())
                .tenantId(cliente.getTenantId())
                .nombre(cliente.getNombre())
                .apellido(cliente.getApellido())
                .email(request.getEmail())
                .password(passwordEncoder.encode(request.getPassword()))
                .rol(RolUsuario.CLIENTE)
                .clienteId(cliente.getId())
                .activo(true)
                .build());

        String token = jwtService.generateToken(user.getEmail(), Map.of(
                "id", user.getId(),
                "tenantId", user.getTenantId(),
                "rol", user.getRol().name(),
                "clienteId", cliente.getId()
        ));

        auditService.registrar(cliente.getTenantId(), user.getId(), user.getNombre(),
                "REGISTRO_CLIENTE", "Usuario", user.getId(),
                "Cliente registrado exitosamente");

        String tenantNombre = tenantRepo.findById(cliente.getTenantId())
                .map(t -> t.getNombre())
                .orElse("SmartFlow BPM");
        emailService.enviarBienvenidaCliente(user, tenantNombre, request.getCi());

        return UsuarioDTO.builder()
                .id(user.getId())
                .tenantId(user.getTenantId())
                .nombre(user.getNombre())
                .apellido(user.getApellido())
                .email(user.getEmail())
                .rol(user.getRol())
                .activo(true)
                .token(token)
                .clienteId(cliente.getId())
                .build();
    }

    /**
     * Login con email + password. Retorna UsuarioDTO con JWT token.
     */
    @PostMapping("/login")
    public UsuarioDTO login(@Valid @RequestBody LoginRequest request) {
        // Spring Security valida credenciales (BCrypt)
        authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(request.getEmail(), request.getPassword())
        );

        Usuario user = usuarioRepo.findByEmail(request.getEmail())
                .orElseThrow(() -> new BusinessRuleException("Credenciales inválidas."));

        if (!user.isActivo()) {
            throw new BusinessRuleException("Su cuenta ha sido suspendida. Contacte al administrador.");
        }

        String tenantNombre = tenantRepo.findById(user.getTenantId())
                .map(Tenant::getNombre).orElse("Desconocido");

        // Generar JWT con claims de multi-tenancy
        java.util.Map<String, Object> claims = new java.util.HashMap<>();
        claims.put("id", user.getId());
        claims.put("tenantId", user.getTenantId());
        claims.put("rol", user.getRol().name());
        if (user.getClienteId() != null) {
            claims.put("clienteId", user.getClienteId());
        }

        String token = jwtService.generateToken(user.getEmail(), claims);

        auditService.registrar(user.getTenantId(), user.getId(), user.getNombre(),
                "LOGIN", "Usuario", user.getId(), "Inicio de sesión exitoso");

        return UsuarioDTO.builder()
                .id(user.getId())
                .tenantId(user.getTenantId())
                .tenantNombre(tenantNombre)
                .nombre(user.getNombre())
                .apellido(user.getApellido())
                .email(user.getEmail())
                .telefono(user.getTelefono())
                .cargo(user.getCargo())
                .departamento(user.getDepartamento())
                .departamentoId(user.getDepartamentoId())
                .rol(user.getRol())
                .activo(user.isActivo())
                .creadoEn(user.getCreadoEn() != null ? user.getCreadoEn().toString() : null)
                .token(token)
                .clienteId(user.getClienteId())
                .build();
    }

    /**
     * Registro de empresa. Crea Tenant + Usuario Admin con JWT token.
     */
    @PostMapping("/registro-empresa")
    @ResponseStatus(HttpStatus.CREATED)
    public UsuarioDTO registroEmpresa(@Valid @RequestBody RegistroEmpresaRequest request) {
        if (usuarioRepo.existsByEmail(request.getEmail())) {
            throw new BusinessRuleException("El email '" + request.getEmail() + "' ya está registrado.");
        }

        Tenant nuevaEmpresa = Tenant.builder()
                .id(UUID.randomUUID().toString())
                .nombre(request.getNombreEmpresa())
                .emailContacto(request.getEmail())
                .monedaPreferida("BOB".equalsIgnoreCase(request.getMonedaPreferida()) ? "BOB" : "USD")
                .planSuscripcion(com.bpm.inteligente.domain.enums.PlanSuscripcion.STARTER)
                .estadoSuscripcion(com.bpm.inteligente.domain.enums.EstadoSuscripcion.TRIALING)
                .build();
        nuevaEmpresa.aplicarLimitesDePlan(com.bpm.inteligente.domain.enums.PlanSuscripcion.STARTER);
        Tenant tenant = tenantRepo.save(nuevaEmpresa);

        Usuario admin = usuarioRepo.save(Usuario.builder()
                .id(UUID.randomUUID().toString())
                .tenantId(tenant.getId())
                .nombre(request.getNombreAdmin())
                .email(request.getEmail())
                .password(passwordEncoder.encode(request.getPassword()))
                .rol(RolUsuario.ADMINISTRADOR)
                .build());

        String token = jwtService.generateToken(admin.getEmail(), Map.of(
                "id", admin.getId(),
                "tenantId", admin.getTenantId(),
                "rol", admin.getRol().name()
        ));

        auditService.registrar(tenant.getId(), admin.getId(), admin.getNombre(),
                "REGISTRO_EMPRESA", "Tenant", tenant.getId(),
                "Registró empresa '" + tenant.getNombre() + "'");

        emailService.enviarBienvenidaEmpresa(tenant, admin, request.getPlanInicial());

        return UsuarioDTO.builder()
                .id(admin.getId())
                .tenantId(tenant.getId())
                .tenantNombre(tenant.getNombre())
                .nombre(admin.getNombre())
                .email(admin.getEmail())
                .rol(admin.getRol())
                .activo(true)
                .token(token)
                .build();
    }

    /**
     * Recibe solicitudes comerciales o de soporte desde el Landing Page (/inicio),
     * registra un trámite público rastreable en /tracking/{codigo} y envía confirmación HTML por Gmail SMTP.
     */
    @PostMapping("/contacto-landing")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> contactoLanding(@RequestBody Map<String, String> payload) {
        String nombre = payload.getOrDefault("nombre", "").trim();
        String empresa = payload.getOrDefault("empresa", "").trim();
        String email = payload.getOrDefault("email", "").trim();
        String planInteres = payload.getOrDefault("planInteres", "Consulta General").trim();
        String mensaje = payload.getOrDefault("mensaje", "").trim();

        if (nombre.isEmpty() || email.isEmpty() || mensaje.isEmpty()) {
            throw new BusinessRuleException("Nombre completo, correo corporativo y mensaje son obligatorios.");
        }

        String codigo = "SF-CRM-2026-" + (1000 + new java.util.Random().nextInt(9000));
        while (tramiteRepo.existsById(codigo) || tramiteRepo.existsByCodigoSeguimiento(codigo)) {
            codigo = "SF-CRM-2026-" + (1000 + new java.util.Random().nextInt(9000));
        }

        java.time.Instant now = java.time.Instant.now();
        String clienteLabel = empresa.isEmpty() ? nombre : nombre + " (" + empresa + ")";

        com.bpm.inteligente.domain.Tramite tramiteCrm = com.bpm.inteligente.domain.Tramite.builder()
                .id(codigo)
                .codigoSeguimiento(codigo)
                .politicaId("SMARTFLOW-CRM:" + planInteres)
                .tenantId("smartflow-public")
                .clienteNombre(clienteLabel)
                .documentoCliente(email)
                .estado(com.bpm.inteligente.domain.enums.EstadoTramite.EN_PROGRESO)
                .iniciadoEn(now)
                .build();
        tramiteRepo.save(tramiteCrm);

        java.util.List<com.bpm.inteligente.domain.RegistroActividad> pasos = java.util.List.of(
                com.bpm.inteligente.domain.RegistroActividad.builder()
                        .id(UUID.randomUUID().toString())
                        .tramiteId(codigo)
                        .tenantId("smartflow-public")
                        .actividadId("crm-step-1")
                        .actividadNombre("Recepción de Solicitud Web y Confirmación por Correo")
                        .departamentoId("Portal Oficial SmartFlow CRM")
                        .estado(com.bpm.inteligente.domain.enums.EstadoRegistro.HECHO)
                        .ejecutadoPor("Motor Automatizado SmartFlow")
                        .notas("Solicitud registrada para " + nombre + " (" + email + "). Mensaje: \"" + mensaje + "\"")
                        .asignadoEn(now.minusSeconds(5))
                        .completadoEn(now)
                        .build(),
                com.bpm.inteligente.domain.RegistroActividad.builder()
                        .id(UUID.randomUUID().toString())
                        .tramiteId(codigo)
                        .tenantId("smartflow-public")
                        .actividadId("crm-step-2")
                        .actividadNombre("Evaluación Técnica y Asignación de Especialista (SLA <= 8 h)")
                        .departamentoId("Ingeniería Preventa & Mesa de Ayuda N2")
                        .estado(com.bpm.inteligente.domain.enums.EstadoRegistro.EN_PROGRESO)
                        .ejecutadoPor("Equipo SmartFlow Technologies S.R.L.")
                        .notas("En atención prioritaria bajo " + planInteres)
                        .asignadoEn(now)
                        .build(),
                com.bpm.inteligente.domain.RegistroActividad.builder()
                        .id(UUID.randomUUID().toString())
                        .tramiteId(codigo)
                        .tenantId("smartflow-public")
                        .actividadId("crm-step-3")
                        .actividadNombre("Contacto Directo, Demostración Guiada y Resolución")
                        .departamentoId("Consultoría SaaS B2B")
                        .estado(com.bpm.inteligente.domain.enums.EstadoRegistro.PENDIENTE)
                        .notas("Programado dentro de la ventana SLA comprometida.")
                        .asignadoEn(now.plusSeconds(1))
                        .build()
        );
        registroRepo.saveAll(pasos);

        boolean emailEnviado = emailService.enviarConfirmacionContactoLanding(
                codigo, nombre, empresa, email, planInteres, mensaje
        );

        auditService.registrar("smartflow-public", email, nombre,
                "CONTACTO_LANDING", "Tramite", codigo,
                "Ticket CRM '" + codigo + "' registrado desde Landing Page (SMTP: " + emailEnviado + ")");

        return Map.of(
                "codigoSeguimiento", codigo,
                "emailEnviado", emailEnviado,
                "emailDestino", email,
                "trackingUrl", "/tracking/" + codigo
        );
    }
}
