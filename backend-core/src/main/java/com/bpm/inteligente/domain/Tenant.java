package com.bpm.inteligente.domain;

import com.bpm.inteligente.domain.enums.EstadoSuscripcion;
import com.bpm.inteligente.domain.enums.PlanSuscripcion;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "tenants")
public class Tenant {

    @Id
    private String id;

    @Indexed(unique = true)
    private String nombre;

    private String nit;
    private String direccion;
    private String industria;
    private String sitioWeb;
    private String telefonoInstitucional;
    private String emailContacto;
    private String logoUrl;
    private String lema;

    // ── Suscripción SaaS & Facturación Stripe Multi-Moneda ──
    @Builder.Default
    private PlanSuscripcion planSuscripcion = PlanSuscripcion.STARTER;

    @Builder.Default
    private EstadoSuscripcion estadoSuscripcion = EstadoSuscripcion.TRIALING;

    @Builder.Default
    private String intervaloFacturacion = "MONTH"; // MONTH | YEAR

    @Builder.Default
    private String monedaPreferida = "USD"; // USD | BOB

    private String stripeCustomerId;
    private String stripeSubscriptionId;
    private String stripePriceId;

    @Builder.Default
    private Instant fechaFinPeriodoActual = Instant.now().plus(14, ChronoUnit.DAYS);

    @Builder.Default
    private boolean cancelarAlFinalizarPeriodo = false;

    private Integer limiteUsuarios;
    private Integer limitePoliticasActivas;
    private Integer limiteTramitesMes;
    private Long limiteStorageBytes;

    @Builder.Default
    private Instant creadoEn = Instant.now();

    @Builder.Default
    private Instant actualizadoEn = Instant.now();

    public PlanSuscripcion getPlanEfectivo() {
        return planSuscripcion != null ? planSuscripcion : PlanSuscripcion.STARTER;
    }

    public EstadoSuscripcion getEstadoSuscripcionEfectivo() {
        return estadoSuscripcion != null ? estadoSuscripcion : EstadoSuscripcion.TRIALING;
    }

    public int getLimiteUsuariosEfectivo() {
        return limiteUsuarios != null ? limiteUsuarios : getPlanEfectivo().getMaxUsuarios();
    }

    public int getLimitePoliticasActivasEfectivo() {
        return limitePoliticasActivas != null ? limitePoliticasActivas : getPlanEfectivo().getMaxPoliticasActivas();
    }

    public int getLimiteTramitesMesEfectivo() {
        return limiteTramitesMes != null ? limiteTramitesMes : getPlanEfectivo().getMaxTramitesMes();
    }

    public long getLimiteStorageBytesEfectivo() {
        return limiteStorageBytes != null ? limiteStorageBytes : getPlanEfectivo().getMaxStorageBytes();
    }

    public void aplicarLimitesDePlan(PlanSuscripcion plan) {
        PlanSuscripcion target = plan != null ? plan : PlanSuscripcion.STARTER;
        this.planSuscripcion = target;
        this.limiteUsuarios = target.getMaxUsuarios();
        this.limitePoliticasActivas = target.getMaxPoliticasActivas();
        this.limiteTramitesMes = target.getMaxTramitesMes();
        this.limiteStorageBytes = target.getMaxStorageBytes();
    }
}
