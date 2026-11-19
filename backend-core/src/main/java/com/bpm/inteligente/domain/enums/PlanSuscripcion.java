package com.bpm.inteligente.domain.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.List;

/**
 * Catálogo de planes SaaS B2B con precios multi-moneda (USD internacional y BOB Bolivia)
 * y límites de cuotas por Tenant. El valor -1 indica cuota ilimitada.
 */
@Getter
@RequiredArgsConstructor
public enum PlanSuscripcion {

    STARTER(
            "Starter (Trial 14d)",
            0.0, 0.0,
            0.0, 0.0,
            5,
            3,
            50,
            500L * 1024L * 1024L,
            List.of("MOTOR_BPM", "TRACKING_PUBLICO", "VERIFICACION_QR")
    ),
    PRO(
            "Pro (Business)",
            49.0, 470.0,
            340.0, 3260.0,
            50,
            25,
            2500,
            25L * 1024L * 1024L * 1024L,
            List.of("MOTOR_BPM", "TRACKING_PUBLICO", "VERIFICACION_QR",
                    "ONLYOFFICE", "VOICE_FILLER", "FIRMA_DIGITAL", "WEBHOOKS", "VISION_OCR")
    ),
    ENTERPRISE(
            "Enterprise (Corporate)",
            149.0, 1430.0,
            1035.0, 9935.0,
            -1,
            -1,
            -1,
            250L * 1024L * 1024L * 1024L,
            List.of("MOTOR_BPM", "TRACKING_PUBLICO", "VERIFICACION_QR",
                    "ONLYOFFICE", "VOICE_FILLER", "FIRMA_DIGITAL", "WEBHOOKS", "VISION_OCR",
                    "AGENTE_IA", "PDF_TO_WORKFLOW", "RAG_VECTORIAL", "HEATMAP",
                    "DIGITAL_TWIN", "ONNX_ANALYTICS", "SLA_PREMIUM")
    );

    private final String nombreComercial;
    private final double precioMensualUsd;
    private final double precioAnualUsd;
    private final double precioMensualBob;
    private final double precioAnualBob;
    private final int maxUsuarios;
    private final int maxPoliticasActivas;
    private final int maxTramitesMes;
    private final long maxStorageBytes;
    private final List<String> features;

    public double getPrecio(String intervalo, String moneda) {
        boolean anual = "YEAR".equalsIgnoreCase(intervalo) || "ANUAL".equalsIgnoreCase(intervalo);
        boolean esBob = "BOB".equalsIgnoreCase(moneda) || "BS".equalsIgnoreCase(moneda);
        if (esBob) {
            return anual ? precioAnualBob : precioMensualBob;
        }
        return anual ? precioAnualUsd : precioMensualUsd;
    }

    public long getPrecioEnCentavos(String intervalo, String moneda) {
        return Math.round(getPrecio(intervalo, moneda) * 100.0);
    }

    public boolean tieneFeature(String featureKey) {
        return features.contains(featureKey);
    }
}
