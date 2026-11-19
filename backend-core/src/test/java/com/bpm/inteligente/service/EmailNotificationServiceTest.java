package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.HistorialSuscripcion;
import com.bpm.inteligente.domain.Tenant;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.domain.enums.PlanSuscripcion;
import com.bpm.inteligente.domain.enums.RolUsuario;
import jakarta.mail.Address;
import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Arrays;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EmailNotificationServiceTest {

    @Mock
    private ObjectProvider<JavaMailSender> mailSenderProvider;

    @Mock
    private JavaMailSender mailSender;

    private EmailNotificationService emailService;

    @BeforeEach
    void setUp() {
        emailService = new EmailNotificationService(mailSenderProvider);
        ReflectionTestUtils.setField(emailService, "fromEmail", "noreply@smartflow-bpm.com.bo");
        ReflectionTestUtils.setField(emailService, "frontendUrl", "http://localhost:4200");
    }

    private void stubMailSender() {
        when(mailSenderProvider.getIfAvailable()).thenReturn(mailSender);
        when(mailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage(Session.getInstance(new Properties())));
    }

    private MimeMessage captureSentMessage() {
        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender, timeout(3000)).send(captor.capture());
        return captor.getValue();
    }

    private String extractHtmlBody(MimeMessage message) throws Exception {
        StringBuilder sb = new StringBuilder();
        appendPartContent(message.getContent(), sb);
        return sb.toString();
    }

    private String extractDecodedContent(MimeMessage message) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append(message.getSubject()).append("\n");
        Address[] recipients = message.getAllRecipients();
        if (recipients != null) {
            Arrays.stream(recipients).forEach(r -> sb.append(r.toString()).append("\n"));
        }
        sb.append(extractHtmlBody(message));
        return sb.toString();
    }

    private void appendPartContent(Object content, StringBuilder sb) throws Exception {
        if (content instanceof String s) {
            sb.append(s).append("\n");
        } else if (content instanceof Multipart mp) {
            for (int i = 0; i < mp.getCount(); i++) {
                BodyPart part = mp.getBodyPart(i);
                appendPartContent(part.getContent(), sb);
            }
        }
    }

    @Test
    void enviarBienvenidaEmpresaBuildsEscapedCorporateHtmlAndLinks() throws Exception {
        stubMailSender();

        Tenant tenant = Tenant.builder()
                .id("ten-test-01")
                .nombre("Empresa <Script> Prueba")
                .emailContacto("admin@prueba.bo")
                .monedaPreferida("BOB")
                .build();
        Usuario admin = Usuario.builder()
                .id("usr-admin-01")
                .nombre("Diego")
                .email("admin@prueba.bo")
                .rol(RolUsuario.ADMINISTRADOR)
                .build();

        emailService.enviarBienvenidaEmpresa(tenant, admin, "PRO");

        MimeMessage sent = captureSentMessage();
        String decoded = extractDecodedContent(sent);
        String htmlOnly = extractHtmlBody(sent);
        assertTrue(decoded.contains("admin@prueba.bo"));
        assertTrue(htmlOnly.contains("SmartFlow"));
        assertTrue(htmlOnly.contains("ten-test-01"));
        assertTrue(htmlOnly.contains("PRO"));
        assertTrue(htmlOnly.contains("http://localhost:4200/login"));
        assertTrue(htmlOnly.contains("http://localhost:4200/inicio"));
        assertTrue(htmlOnly.contains("Empresa &lt;Script&gt; Prueba"));
        assertFalse(htmlOnly.contains("<Script>"));
    }

    @Test
    void enviarBienvenidaClienteIncludesQrVerificationAndPortalCta() throws Exception {
        stubMailSender();

        Usuario cliente = Usuario.builder()
                .id("usr-cli-01")
                .nombre("Lucia")
                .apellido("Mendoza")
                .email("lucia@cliente.bo")
                .rol(RolUsuario.CLIENTE)
                .build();

        emailService.enviarBienvenidaCliente(cliente, "Gobernación Santa Cruz", "8945123 SC");

        String decoded = extractDecodedContent(captureSentMessage());
        assertTrue(decoded.contains("lucia@cliente.bo"));
        assertTrue(decoded.contains("8945123 SC"));
        assertTrue(decoded.contains("SHA-256"));
        assertTrue(decoded.contains("http://localhost:4200/tracking"));
    }

    @Test
    void enviarBienvenidaUsuarioInternoIncludesRoleAndInitialPassword() throws Exception {
        stubMailSender();

        Usuario interno = Usuario.builder()
                .id("usr-func-01")
                .nombre("Carlos")
                .apellido("Rojas")
                .email("carlos@empresa.bo")
                .rol(RolUsuario.FUNCIONARIO)
                .departamento("Legal")
                .build();

        emailService.enviarBienvenidaUsuarioInterno(interno, "Constructora Andina", "ClaveTemp#2026");

        String decoded = extractDecodedContent(captureSentMessage());
        assertTrue(decoded.contains("carlos@empresa.bo"));
        assertTrue(decoded.contains("FUNCIONARIO"));
        assertTrue(decoded.contains("Legal"));
        assertTrue(decoded.contains("ClaveTemp#2026"));
    }

    @Test
    void enviarConfirmacionSuscripcionFallsBackToTenantContactAndFormatsAmount() throws Exception {
        stubMailSender();

        Tenant tenant = Tenant.builder()
                .id("ten-pro-01")
                .nombre("Clínica Central S.R.L.")
                .emailContacto("facturacion@clinica.bo")
                .fechaFinPeriodoActual(Instant.parse("2026-12-18T12:00:00Z"))
                .build();
        HistorialSuscripcion historial = HistorialSuscripcion.builder()
                .id("hist-01")
                .stripeInvoiceId("in_test_9988")
                .plan(PlanSuscripcion.PRO)
                .intervalo("monthly")
                .moneda("USD")
                .monto(49.0)
                .estado("PAID")
                .emailFacturacion("")
                .build();

        emailService.enviarConfirmacionSuscripcion(tenant, historial);

        String decoded = extractDecodedContent(captureSentMessage());
        assertTrue(decoded.contains("facturacion@clinica.bo"));
        assertTrue(decoded.contains("in_test_9988"));
        assertTrue(decoded.contains("49.00 USD") || decoded.contains("49,00 USD"));
        assertTrue(decoded.contains("http://localhost:4200/admin?tab=suscripcion"));
    }

    @Test
    void enviarConfirmacionContactoLandingIncludesTrackingLinkAndSolidButtonColors() throws Exception {
        stubMailSender();

        boolean sent = emailService.enviarConfirmacionContactoLanding(
                "SF-CRM-2026-8421",
                "Diego García",
                "SmartFlow Client S.A.",
                "cliente@empresa.bo",
                "Plan Pro Business ($49 / Bs. 340)",
                "Queremos automatizar 15 trámites."
        );

        assertTrue(sent);
        verify(mailSender, timeout(3000).times(2)).send(any(MimeMessage.class));
        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender, atLeastOnce()).send(captor.capture());
        String htmlOnly = extractHtmlBody(captor.getAllValues().get(0));
        assertTrue(htmlOnly.contains("SF-CRM-2026-8421"));
        assertTrue(htmlOnly.contains("http://localhost:4200/tracking/SF-CRM-2026-8421"));
        assertTrue(htmlOnly.contains("background-color:#2563eb;"));
        assertFalse(htmlOnly.contains("linear-gradient(90deg,#2563eb,#f97316)"));
    }

    @Test
    void enviarCorreoHtmlSyncReturnsFalseGracefullyWhenMailSenderMissing() {
        when(mailSenderProvider.getIfAvailable()).thenReturn(null);
        boolean sent = emailService.enviarCorreoHtmlSync("dest@test.bo", "Prueba", "<p>Hola</p>");
        assertFalse(sent);
    }
}
