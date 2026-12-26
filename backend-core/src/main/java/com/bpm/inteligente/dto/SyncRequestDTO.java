package com.bpm.inteligente.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SyncRequestDTO implements Serializable {

    @NotBlank(message = "El politicaId es obligatorio")
    private String politicaId;

    @NotBlank(message = "El usuarioId es obligatorio")
    private String usuarioId;

    private String clienteId;
    private String documentoCliente;
    private String clienteNombre;
    private String offlineId;
    private String tenantId;
    private int retryCount = 0;

    /** Constructor retrocompatible de 6 argumentos usado por tests unitarios */
    public SyncRequestDTO(String politicaId, String usuarioId, String clienteId,
                          String documentoCliente, String clienteNombre, String offlineId) {
        this.politicaId = politicaId;
        this.usuarioId = usuarioId;
        this.clienteId = clienteId;
        this.documentoCliente = documentoCliente;
        this.clienteNombre = clienteNombre;
        this.offlineId = offlineId;
        this.retryCount = 0;
    }
}
