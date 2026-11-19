package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.HistorialSuscripcion;
import com.bpm.inteligente.domain.Tenant;
import com.bpm.inteligente.domain.Usuario;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CompletableFuture;

/**
 * Servicio corporativo de envío de correos transaccionales vía Gmail SMTP (SmartFlow Technologies S.R.L.).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailNotificationService {

    private final ObjectProvider<JavaMailSender> mailSenderProvider;

    @Value("${spring.mail.username:noreply@smartflow-bpm.com.bo}")
    private String fromEmail;

    @Value("${stripe.frontend-url:http://localhost:4200}")
    private String frontendUrl;

    private static final DateTimeFormatter FECHA_FMT =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.of("America/La_Paz"));

    /**
     * Envía correo HTML de bienvenida cuando una nueva empresa (Tenant) + Administrador se registran.
     */
    public void enviarBienvenidaEmpresa(Tenant tenant, Usuario admin, String planElegido) {
        if (admin == null || admin.getEmail() == null || admin.getEmail().isBlank()) return;

        String planTexto = (planElegido != null && !planElegido.isBlank() && !"STARTER".equalsIgnoreCase(planElegido))
                ? "Trial 14 Días (Selección: " + planElegido.toUpperCase() + " — pendiente de Checkout Stripe)"
                : "Plan Básico Starter (Prueba Gratuita 14 Días)";

        String body = buildCorporateEmailHtml(
                "Bienvenido a SmartFlow BPM Inteligente",
                "Tu espacio empresarial Multi-Tenant ha sido creado y asegurado exitosamente.",
                admin.getNombre(),
                "Hola " + escapeHtml(admin.getNombre()) + ", tu organización <strong>" + escapeHtml(tenant.getNombre())
                        + "</strong> ya está lista para orquestar trámites, modelar flujos con IA y colaborar en tiempo real.",
                new String[][]{
                        {"Organización / Tenant", escapeHtml(tenant.getNombre())},
                        {"ID de Workspace", escapeHtml(tenant.getId())},
                        {"Correo Administrador", escapeHtml(admin.getEmail())},
                        {"Rol Asignado", "ADMINISTRADOR (Control Total + Stripe)"},
                        {"Plan Activo", escapeHtml(planTexto)},
                        {"Moneda Configurada", escapeHtml(tenant.getMonedaPreferida() != null ? tenant.getMonedaPreferida() : "USD")}
                },
                buildModulesBlock(true),
                "Ingresar al Panel Administrador",
                frontendUrl + "/login",
                "Explorar Sitio Web Oficial",
                frontendUrl + "/inicio"
        );

        enviarAsync(
                admin.getEmail(),
                "Bienvenido a SmartFlow Technologies — Tu Workspace '" + tenant.getNombre() + "' está listo",
                body
        );
    }

    /**
     * Envía correo HTML de bienvenida cuando un cliente externo activa su portal ciudadano.
     */
    public void enviarBienvenidaCliente(Usuario clienteUser, String tenantNombre, String ci) {
        if (clienteUser == null || clienteUser.getEmail() == null || clienteUser.getEmail().isBlank()) return;

        String nombreCompleto = (clienteUser.getNombre() + " " +
                (clienteUser.getApellido() != null ? clienteUser.getApellido() : "")).trim();

        String body = buildCorporateEmailHtml(
                "Portal de Trámites Activado",
                "Tu cuenta de seguimiento ciudadano en tiempo real ya se encuentra habilitada.",
                nombreCompleto,
                "Hola " + escapeHtml(nombreCompleto) + ", ya puedes ingresar al Portal del Cliente de <strong>"
                        + escapeHtml(tenantNombre) + "</strong> para radicar solicitudes por voz o texto, descargar constancias con sello QR SHA-256 y recibir alertas instantáneas.",
                new String[][]{
                        {"Titular de la Cuenta", escapeHtml(nombreCompleto)},
                        {"Institución Asociada", escapeHtml(tenantNombre)},
                        {"Documento / CI", escapeHtml(ci != null ? ci : "Registrado")},
                        {"Correo de Acceso", escapeHtml(clienteUser.getEmail())},
                        {"Rol en Sistema", "CLIENTE / SOLICITANTE EXTERNO"},
                        {"Seguimiento QR", "Habilitado con verificación SHA-256"}
                },
                buildModulesBlock(false),
                "Ir a Mis Trámites",
                frontendUrl + "/login",
                "Verificar Trámite por QR",
                frontendUrl + "/tracking"
        );

        enviarAsync(
                clienteUser.getEmail(),
                "SmartFlow BPM — Cuenta de Cliente Activada en " + tenantNombre,
                body
        );
    }

    /**
     * Envía credenciales y bienvenida cuando un administrador crea un funcionario o diseñador interno.
     */
    public void enviarBienvenidaUsuarioInterno(Usuario nuevo, String tenantNombre, String passwordTemporal) {
        if (nuevo == null || nuevo.getEmail() == null || nuevo.getEmail().isBlank()) return;

        String nombreCompleto = (nuevo.getNombre() + " " +
                (nuevo.getApellido() != null ? nuevo.getApellido() : "")).trim();

        String body = buildCorporateEmailHtml(
                "Acceso Corporativo Habilitado",
                "El administrador de " + tenantNombre + " creó tu cuenta operativa en SmartFlow BPM.",
                nombreCompleto,
                "Hola " + escapeHtml(nombreCompleto) + ", te damos la bienvenida al equipo operativo de <strong>"
                        + escapeHtml(tenantNombre) + "</strong>. Ya cuentas con acceso al diseñador BPM, edición colaborativa Yjs CRDT y cliente móvil Flutter Offline-First.",
                new String[][]{
                        {"Colaborador", escapeHtml(nombreCompleto)},
                        {"Organización", escapeHtml(tenantNombre)},
                        {"Correo Corporativo", escapeHtml(nuevo.getEmail())},
                        {"Rol Asignado", escapeHtml(nuevo.getRol() != null ? nuevo.getRol().name() : "FUNCIONARIO")},
                        {"Departamento / Área", escapeHtml(nuevo.getDepartamento() != null ? nuevo.getDepartamento() : "Operaciones")},
                        {"Contraseña Inicial", escapeHtml(passwordTemporal != null ? passwordTemporal : "Definida por Administrador")}
                },
                buildModulesBlock(true),
                "Iniciar Sesión Ahora",
                frontendUrl + "/login",
                "Centro de Ayuda y FAQ",
                frontendUrl + "/inicio?section=soporte"
        );

        enviarAsync(
                nuevo.getEmail(),
                "Bienvenido al equipo de " + tenantNombre + " — Credenciales SmartFlow BPM",
                body
        );
    }

    /**
     * Envía comprobante HTML de confirmación cuando se completa una suscripción SaaS con Stripe.
     */
    public void enviarConfirmacionSuscripcion(Tenant tenant, HistorialSuscripcion historial) {
        String destino = (historial.getEmailFacturacion() != null && !historial.getEmailFacturacion().isBlank())
                ? historial.getEmailFacturacion()
                : tenant.getEmailContacto();
        if (destino == null || destino.isBlank()) return;

        String montoTexto = String.format("%.2f %s",
                historial.getMonto() != null ? historial.getMonto() : 0.0,
                historial.getMoneda() != null ? historial.getMoneda() : "USD");

        String body = buildCorporateEmailHtml(
                "Suscripción Corporativa Activada",
                "Tu plan SaaS en SmartFlow Technologies S.R.L. fue confirmado vía Stripe Billing.",
                tenant.getNombre(),
                "Confirmamos la activación exitosa del plan <strong>" + escapeHtml(historial.getPlan().getNombreComercial())
                        + "</strong> para <strong>" + escapeHtml(tenant.getNombre()) + "</strong>. Todas las cuotas y capacidades de Inteligencia Artificial están habilitadas.",
                new String[][]{
                        {"Organización", escapeHtml(tenant.getNombre())},
                        {"Plan Contratado", escapeHtml(historial.getPlan().getNombreComercial())},
                        {"Ciclo y Moneda", escapeHtml(historial.getIntervalo() + " · " + historial.getMoneda())},
                        {"Monto Procesado", escapeHtml(montoTexto)},
                        {"Referencia / Factura", escapeHtml(historial.getStripeInvoiceId() != null ? historial.getStripeInvoiceId() : historial.getId())},
                        {"Estado del Pago", escapeHtml(historial.getEstado() != null ? historial.getEstado() : "PAID")},
                        {"Vigencia Hasta", tenant.getFechaFinPeriodoActual() != null ? FECHA_FMT.format(tenant.getFechaFinPeriodoActual()) : "Renovación activa"}
                },
                buildModulesBlock(true),
                "Abrir Panel de Suscripción",
                frontendUrl + "/admin?tab=suscripcion",
                "Soporte Prioritario SLA",
                frontendUrl + "/inicio?section=soporte"
        );

        enviarAsync(
                destino,
                "Confirmación Stripe — Plan " + historial.getPlan().getNombreComercial() + " Activado (" + tenant.getNombre() + ")",
                body
        );
    }

    /**
     * Envía confirmación HTML real con código de ticket rastreable cuando un cliente envía el formulario del Landing Page.
     */
    public boolean enviarConfirmacionContactoLanding(
            String codigoTicket,
            String nombre,
            String empresa,
            String emailDestino,
            String planInteres,
            String mensaje
    ) {
        if (emailDestino == null || emailDestino.isBlank()) return false;

        String body = buildCorporateEmailHtml(
                "Solicitud Registrada — Ticket #" + codigoTicket,
                "Hemos recibido tu solicitud en SmartFlow Technologies S.R.L. y ya puedes rastrearla en vivo.",
                nombre,
                "Hola <strong>" + escapeHtml(nombre) + "</strong>, confirmamos la recepción de tu consulta comercial o soporte técnico. Puedes consultar el avance en tiempo real desde nuestro Portal de Tracking usando el código <strong style='color:#2563eb;'>" + escapeHtml(codigoTicket) + "</strong>.",
                new String[][]{
                        {"Código de Seguimiento", escapeHtml(codigoTicket)},
                        {"Solicitante", escapeHtml(nombre)},
                        {"Empresa / Institución", escapeHtml(empresa != null && !empresa.isBlank() ? empresa : "Particular / En evaluación")},
                        {"Correo de Contacto", escapeHtml(emailDestino)},
                        {"Plan / Área de Interés", escapeHtml(planInteres != null && !planInteres.isBlank() ? planInteres : "Consulta General")},
                        {"Detalle de tu Mensaje", escapeHtml(mensaje)},
                        {"Compromiso de Respuesta", "SLA <= 8 horas hábiles (En Progreso)"}
                },
                buildModulesBlock(true),
                "Rastrear mi Solicitud en Vivo (" + codigoTicket + ")",
                frontendUrl + "/tracking/" + codigoTicket,
                "Iniciar Sesión en SmartFlow",
                frontendUrl + "/login"
        );

        boolean enviado = enviarCorreoHtmlSync(
                emailDestino.trim(),
                "SmartFlow Technologies — Ticket #" + codigoTicket + " Registrado",
                body
        );

        if (fromEmail != null && !fromEmail.isBlank() && !fromEmail.equalsIgnoreCase(emailDestino.trim())) {
            enviarAsync(
                    fromEmail,
                    "[Copia CRM SmartFlow] Nuevo Ticket #" + codigoTicket + " (" + nombre + ")",
                    body
            );
        }

        return enviado;
    }

    /**
     * Envío asíncrono no bloqueante para no retardar las respuestas HTTP de registro/pago.
     */
    public void enviarAsync(String destinatario, String asunto, String htmlBody) {
        CompletableFuture.runAsync(() -> enviarCorreoHtmlSync(destinatario, asunto, htmlBody));
    }

    /**
     * Envía un correo HTML síncronamente vía Gmail SMTP y devuelve true si fue aceptado por el servidor SMTP.
     */
    public boolean enviarCorreoHtmlSync(String destinatario, String asunto, String htmlBody) {
        JavaMailSender sender = mailSenderProvider.getIfAvailable();
        if (sender == null) {
            log.warn("JavaMailSender no disponible en contexto; omitiendo correo a {}", destinatario);
            return false;
        }
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(
                    message, MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED, StandardCharsets.UTF_8.name());
            helper.setFrom(fromEmail, "SmartFlow Technologies S.R.L.");
            helper.setTo(destinatario.trim());
            helper.setSubject(asunto);
            helper.setText(htmlBody, true);
            sender.send(message);
            log.info("Correo SMTP enviado exitosamente a '{}' [Asunto: {}]", destinatario, asunto);
            return true;
        } catch (Exception e) {
            log.error("Error al enviar correo SMTP a '{}': {}", destinatario, e.getMessage(), e);
            return false;
        }
    }

    private String buildModulesBlock(boolean isEnterpriseUser) {
        if (!isEnterpriseUser) {
            return "<div style='margin:20px 0;padding:16px;border-radius:12px;background:#f1f5f9;border:1px solid #cbd5e1;'>"
                    + "<p style='margin:0 0 8px 0;font-size:13px;font-weight:700;color:#1e3a8a;'>¿Qué puedes hacer ahora en SmartFlow?</p>"
                    + "<ul style='margin:0;padding-left:18px;font-size:12.5px;color:#334155;line-height:1.6;'>"
                    + "<li>Radicar trámites guiados con extracción semántica por voz o texto (Groq LPU).</li>"
                    + "<li>Monitorear el avance en tiempo real mediante WebSockets y notificaciones Push.</li>"
                    + "<li>Validar certificados emitidos con código QR y firma criptográfica SHA-256.</li>"
                    + "</ul></div>";
        }
        return "<div style='margin:20px 0;padding:16px;border-radius:12px;background:#f8fafc;border:1px solid #cbd5e1;'>"
                + "<p style='margin:0 0 8px 0;font-size:13px;font-weight:700;color:#1e3a8a;'>Ecosistema SmartFlow Habilitado para tu Organización</p>"
                + "<ul style='margin:0;padding-left:18px;font-size:12.5px;color:#334155;line-height:1.6;'>"
                + "<li><strong>Diseñador BPMN 2.5+ &amp; Voz/PDF IA:</strong> Crea flujos desde audio Whisper o reglamentos PDF en &lt; 450 ms.</li>"
                + "<li><strong>Colaboración CRDT en Tiempo Real:</strong> Redacción concurrente sin conflictos vía Yjs + Redis Pub/Sub.</li>"
                + "<li><strong>App Móvil Flutter Offline-First:</strong> Trabajo en campo sin conexión con Sync Worker automático.</li>"
                + "<li><strong>Analítica ONNX Runtime:</strong> Detección temprana de anomalías SLA y Gemelo Digital What-If.</li>"
                + "</ul></div>";
    }

    private String buildCorporateEmailHtml(
            String headline,
            String subheadline,
            String destinatarioNombre,
            String introParagraph,
            String[][] summaryRows,
            String extraBlockHtml,
            String primaryBtnText,
            String primaryBtnUrl,
            String secondaryBtnText,
            String secondaryBtnUrl
    ) {
        StringBuilder rowsHtml = new StringBuilder();
        for (int i = 0; i < summaryRows.length; i++) {
            String bg = (i % 2 == 0) ? "#ffffff" : "#f8fafc";
            rowsHtml.append("<tr style='background:").append(bg).append(";'>")
                    .append("<td style='padding:10px 14px;font-size:12px;color:#475569;font-weight:600;border-bottom:1px solid #e2e8f0;width:40%;'>")
                    .append(summaryRows[i][0])
                    .append("</td>")
                    .append("<td style='padding:10px 14px;font-size:12.5px;color:#0f172a;font-weight:700;border-bottom:1px solid #e2e8f0;'>")
                    .append(summaryRows[i][1])
                    .append("</td>")
                    .append("</tr>");
        }

        return "<!DOCTYPE html><html lang='es'><head><meta charset='UTF-8'></head>"
                + "<body style='margin:0;padding:0;background-color:#0f172a;font-family:Segoe UI,Roboto,Helvetica,Arial,sans-serif;'>"
                + "<table role='presentation' width='100%' cellspacing='0' cellpadding='0' style='background-color:#0f172a;padding:28px 12px;'>"
                + "<tr><td align='center'>"
                + "<table role='presentation' width='620' cellspacing='0' cellpadding='0' style='max-width:620px;width:100%;background-color:#ffffff;border-radius:18px;overflow:hidden;box-shadow:0 20px 50px rgba(0,0,0,0.35);'>"

                // Header Solid Cobalt Blue with Clean Orange Bottom Accent
                + "<tr><td style='background-color:#1e3a8a;border-bottom:4px solid #f97316;padding:28px 32px;color:#ffffff;'>"
                + "<div style='font-size:22px;font-weight:900;letter-spacing:-0.4px;margin-bottom:4px;'>"
                + "Smart<span style='color:#fb923c;'>Flow</span>"
                + "<span style='font-size:10px;text-transform:uppercase;letter-spacing:1.6px;margin-left:8px;padding:3px 8px;border-radius:999px;background:rgba(255,255,255,0.16);color:#e2e8f0;'>BPM SaaS</span>"
                + "</div>"
                + "<div style='font-size:10px;text-transform:uppercase;letter-spacing:2px;color:#cbd5e1;margin-bottom:16px;'>Technology Solutions B2B · Santa Cruz, Bolivia</div>"
                + "<h1 style='margin:0 0 6px 0;font-size:23px;line-height:1.25;font-weight:800;color:#ffffff;'>" + escapeHtml(headline) + "</h1>"
                + "<p style='margin:0;font-size:13.5px;color:#e2e8f0;line-height:1.45;'>" + escapeHtml(subheadline) + "</p>"
                + "</td></tr>"

                // Body
                + "<tr><td style='padding:28px 32px;color:#1e293b;'>"
                + "<p style='margin:0 0 18px 0;font-size:14px;line-height:1.65;color:#334155;'>" + introParagraph + "</p>"

                // Summary Table
                + "<table role='presentation' width='100%' cellspacing='0' cellpadding='0' style='border:1px solid #cbd5e1;border-radius:12px;overflow:hidden;border-collapse:collapse;margin-bottom:18px;'>"
                + "<tr><td colspan='2' style='background:#1e3a8a;color:#ffffff;padding:10px 14px;font-size:11.5px;font-weight:800;text-transform:uppercase;letter-spacing:1px;'>Resumen de Registro Oficial</td></tr>"
                + rowsHtml
                + "</table>"

                + extraBlockHtml

                // Action Buttons
                + "<table role='presentation' width='100%' cellspacing='0' cellpadding='0' style='margin:24px 0 10px 0;'><tr><td align='center'>"
                + "<a href='" + escapeHtml(primaryBtnUrl) + "' style='display:inline-block;padding:13px 24px;border-radius:12px;background-color:#2563eb;color:#ffffff;font-size:13.5px;font-weight:800;text-decoration:none;margin:4px;'>"
                + escapeHtml(primaryBtnText) + "</a>"
                + "<a href='" + escapeHtml(secondaryBtnUrl) + "' style='display:inline-block;padding:12px 20px;border-radius:12px;background:#f1f5f9;border:1px solid #cbd5e1;color:#1e293b;font-size:13px;font-weight:700;text-decoration:none;margin:4px;'>"
                + escapeHtml(secondaryBtnText) + "</a>"
                + "</td></tr></table>"

                + "<p style='margin:20px 0 0 0;font-size:11.5px;color:#64748b;line-height:1.5;text-align:center;'>"
                + "<em>\"Inteligencia y agilidad en cada proceso\"</em><br/>"
                + "¿Necesitas asistencia técnica? Escribe a <a href='mailto:soporte@smartflow-bpm.com.bo' style='color:#2563eb;font-weight:700;'>soporte@smartflow-bpm.com.bo</a> o consulta al Chatbot IA 24/7 en nuestro sitio web."
                + "</p>"
                + "</td></tr>"

                // Footer
                + "<tr><td style='background:#f8fafc;border-top:1px solid #e2e8f0;padding:16px 32px;text-align:center;font-size:11px;color:#64748b;line-height:1.5;'>"
                + "<strong>SmartFlow Technologies S.R.L.</strong> · U.A.G.R.M. Taller de Grado I (Grupo 30) · Santa Cruz de la Sierra, Bolivia<br/>"
                + "Cumplimiento normativo Ley N.º 164 (TIC Bolivia), Ley N.º 453 y estándares GDPR."
                + "</td></tr>"

                + "</table></td></tr></table></body></html>";
    }

    private String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
