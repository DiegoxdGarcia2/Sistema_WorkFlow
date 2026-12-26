package com.bpm.inteligente.domain;

import com.bpm.inteligente.domain.enums.TipoActividad;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Actividad {

    private String id;
    private String nombre;
    private TipoActividad tipo;
    private boolean esInicial;
    private boolean esFinal;
    private int orden;

    /** Estilo visual del nodo */
    private String color; // Color hex del nodo (ej: "#6366f1")
    private String descripcion; // Descripción larga
    @Builder.Default
    private int ancho = 220; // Ancho en px
    @Builder.Default
    private int alto = 80; // Alto en px
    @Builder.Default
    private String fontSize = "md"; // "sm", "md", "lg"

    /** Posición en el canvas */
    private Double posX;
    private Double posY;

    /** JSON Schema del formulario dinámico para esta actividad */
    private Map<String, Object> esquemaFormulario;

    private String plantillaId;

    /** SLA máximo en minutos para la actividad (opcional, para monitoreo Watchdog) */
    private Integer slaMinutos;

    /** Si la actividad requiere firma electrónica (rúbrica o PIN) al completarse */
    @Builder.Default
    private boolean requiereFirmaElectronica = false;

    /** Configuración para nodos automáticos WEBHOOK */
    private String webhookUrl;
    private String webhookMetodo;
    private Map<String, String> webhookHeaders;

    /** Prompt/instrucción de sistema para nodos automáticos AGENTE_IA */
    private String agenteIaInstruccion;

    @Builder.Default
    private boolean agenteIaFalloBloquea = false;

    @Builder.Default
    private java.util.List<String> documentosRequeridos = new java.util.ArrayList<>();
}
