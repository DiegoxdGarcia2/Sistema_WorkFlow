package com.bpm.inteligente.dto;

import com.bpm.inteligente.domain.enums.EstadoSuscripcion;
import com.bpm.inteligente.domain.enums.PlanSuscripcion;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TenantDTO {
    private String id;
    private String nombre;
    private String nit;
    private String direccion;
    private String industria;
    private String sitioWeb;
    private String telefonoInstitucional;
    private String emailContacto;
    private String logoUrl;
    private String lema;
    private PlanSuscripcion planSuscripcion;
    private EstadoSuscripcion estadoSuscripcion;
    private String intervaloFacturacion;
    private String monedaPreferida;
    private Instant fechaFinPeriodoActual;
    private boolean cancelarAlFinalizarPeriodo;
    private Integer limiteUsuarios;
    private Integer limitePoliticasActivas;
    private Integer limiteTramitesMes;
    private Long limiteStorageBytes;
    private Instant creadoEn;
}
