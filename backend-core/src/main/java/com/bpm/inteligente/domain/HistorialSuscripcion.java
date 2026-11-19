package com.bpm.inteligente.domain;

import com.bpm.inteligente.domain.enums.PlanSuscripcion;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "historial_suscripciones")
public class HistorialSuscripcion {

    @Id
    private String id;

    @Indexed
    private String tenantId;

    @Indexed(unique = true, sparse = true)
    private String stripeEventId;

    private String stripeSessionId;
    private String stripeInvoiceId;
    private PlanSuscripcion plan;
    private String intervalo; // MONTH | YEAR
    private String moneda;    // USD | BOB
    private Double monto;
    private String estado;    // PAID | PENDING | FAILED | REFUNDED | SIMULATED
    private String tipoEvento;
    private String hostedInvoiceUrl;
    private String invoicePdf;
    private String detalle;
    private String cardBrand;
    private String cardLast4;
    private String titularTarjeta;
    private String nitFacturacion;
    private String emailFacturacion;

    @Builder.Default
    private Instant fecha = Instant.now();
}
