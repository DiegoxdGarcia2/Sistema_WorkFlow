package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.Tenant;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.domain.enums.RolUsuario;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Prueba de integración SMTP real (ejecutar explícitamente con: mvn test -Dtest=EmailNotificationServiceSmtpIT).
 * No lleva sufijo *Test para evitar envíos reales en builds automatizados offline.
 */
class EmailNotificationServiceSmtpIT {

    @Test
    void sendsRealCorporateWelcomeEmailViaGmailSmtp() {
        String mailUser = System.getenv("MAIL_USERNAME");
        String mailPass = System.getenv("MAIL_PASSWORD");
        assumeTrue(mailUser != null && !mailUser.isBlank() && mailPass != null && !mailPass.isBlank(),
                "Requiere MAIL_USERNAME y MAIL_PASSWORD en entorno");

        JavaMailSenderImpl mailSender = new JavaMailSenderImpl();
        mailSender.setHost("smtp.gmail.com");
        mailSender.setPort(587);
        mailSender.setUsername(mailUser);
        mailSender.setPassword(mailPass);
        mailSender.setDefaultEncoding("UTF-8");

        Properties props = mailSender.getJavaMailProperties();
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.starttls.enable", "true");
        props.put("mail.smtp.starttls.required", "true");
        props.put("mail.smtp.connectiontimeout", "10000");
        props.put("mail.smtp.timeout", "10000");
        props.put("mail.smtp.writetimeout", "10000");

        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("javaMailSender", mailSender);
        ObjectProvider<JavaMailSender> provider = bf.getBeanProvider(JavaMailSender.class);

        EmailNotificationService service = new EmailNotificationService(provider);
        ReflectionTestUtils.setField(service, "fromEmail", mailUser);
        ReflectionTestUtils.setField(service, "frontendUrl", "http://localhost:4200");

        Tenant tenant = Tenant.builder()
                .id("smartflow-smtp-check")
                .nombre("SmartFlow Technologies S.R.L.")
                .emailContacto(mailUser)
                .monedaPreferida("USD")
                .build();
        Usuario admin = Usuario.builder()
                .id("adm-check-01")
                .nombre("Diego García")
                .email(mailUser)
                .rol(RolUsuario.ADMINISTRADOR)
                .build();

        String html = buildSampleFromService(service, tenant, admin);
        boolean sent = service.enviarCorreoHtmlSync(
                mailUser,
                "Bienvenido a SmartFlow Technologies — Verificación SMTP Oficial",
                html
        );
        assertTrue(sent, "Gmail SMTP debería aceptar el correo con las credenciales de aplicación configuradas");
    }

    @SuppressWarnings("unchecked")
    private String buildSampleFromService(EmailNotificationService service, Tenant tenant, Usuario admin) {
        return ReflectionTestUtils.invokeMethod(
                service,
                "buildCorporateEmailHtml",
                "Bienvenido a SmartFlow BPM Inteligente",
                "Verificación en vivo de notificaciones transaccionales vía Gmail SMTP.",
                admin.getNombre(),
                "Hola <strong>" + admin.getNombre() + "</strong>, confirmamos que el servidor de notificaciones de <strong>"
                        + tenant.getNombre() + "</strong> quedó conectado y autenticado correctamente con Gmail SMTP.",
                new String[][]{
                        {"Organización / Tenant", tenant.getNombre()},
                        {"Cuenta Emisora SMTP", admin.getEmail()},
                        {"Rol Configurado", "ADMINISTRADOR (Control Total + Stripe)"},
                        {"Plan Activo", "Verificación SaaS Multi-Tenant"},
                        {"Estado SMTP", "STARTTLS Puerto 587 Operativo"}
                },
                ReflectionTestUtils.invokeMethod(service, "buildModulesBlock", true),
                "Abrir SmartFlow BPM",
                "http://localhost:4200/login",
                "Visitar Sitio Web Oficial",
                "http://localhost:4200/inicio"
        );
    }
}
