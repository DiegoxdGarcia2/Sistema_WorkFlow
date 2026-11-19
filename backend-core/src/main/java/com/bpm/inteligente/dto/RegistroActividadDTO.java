package com.bpm.inteligente.dto;

import com.bpm.inteligente.domain.enums.EstadoRegistro;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RegistroActividadDTO {

    private String id;
    private String tramiteId;
    private String actividadId;
    private String actividadNombre;
    private String ejecutadoPor;
    private EstadoRegistro estado;
    private Map<String, Object> esquemaFormulario;
    private Map<String, Object> datosFormulario;
    private String notas;
    private java.util.List<com.bpm.inteligente.domain.RegistroActividad.ArchivoInfo> archivos;
    private Instant asignadoEn;
    private Instant completadoEn;
    private String clienteNombre;
    private String politicaId;
    private boolean requiereFirmaElectronica;
    private String firmaElectronicaDataUrl;
    private String firmanteNombre;
    private Instant firmadoEn;
    private String hashFirma;
    private String razonamientoAgenteIa;
    private boolean alertaSla80Emitida;
    private boolean alertaSla100Emitida;

    @Builder.Default
    private java.util.List<String> documentosRequeridos = new java.util.ArrayList<>();
}
