package com.bpm.inteligente.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.DataBindingPropertyAccessor;
import org.springframework.expression.spel.support.SimpleEvaluationContext;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * Evaluador seguro de expresiones condicionales en transiciones BPM (DECISION / CONDICIONAL).
 * Utiliza SpEL en modo restringido (SimpleEvaluationContext.forReadOnlyDataBinding),
 * sin permitir reflexión ni invocación de tipos Java arbitrarios.
 */
@Slf4j
@Service
public class ConditionEvaluatorService {

    private final ExpressionParser parser = new SpelExpressionParser();

    /**
     * Evalúa una expresión condicional contra los datos acumulados del formulario del trámite.
     * Soporta sintaxis legible como: "monto > 5000 && aprobado == true" o "['monto'] > 5000".
     */
    public boolean evaluar(String condicion, Map<String, Object> datosFormulario) {
        if (condicion == null || condicion.isBlank()) {
            return true;
        }
        String exprClean = condicion.trim();
        if ("else".equalsIgnoreCase(exprClean) || "default".equalsIgnoreCase(exprClean)) {
            return false;
        }

        Map<String, Object> variables = normalizarVariables(datosFormulario);
        try {
            // Normalizar operadores comunes si el diseñador escribió "=" o "AND"/"OR"
            String normalized = normalizarExpresion(exprClean);

            SimpleEvaluationContext context = SimpleEvaluationContext
                    .forPropertyAccessors(DataBindingPropertyAccessor.forReadOnlyAccess())
                    .withRootObject(variables)
                    .build();
            for (Map.Entry<String, Object> entry : variables.entrySet()) {
                context.setVariable(entry.getKey(), entry.getValue());
            }

            // Soportar tanto "monto > 5000" (con #monto o acceso directo a Map) como "['monto'] > 5000"
            String spelExpr = reescribirIdentificadoresComoVariables(normalized, variables);
            Expression expression = parser.parseExpression(spelExpr);
            Boolean result = expression.getValue(context, Boolean.class);
            return Boolean.TRUE.equals(result);
        } catch (Exception ex) {
            log.warn("No se pudo evaluar condición '{}': {}", condicion, ex.getMessage());
            return false;
        }
    }

    private Map<String, Object> normalizarVariables(Map<String, Object> raw) {
        Map<String, Object> clean = new HashMap<>();
        if (raw == null) return clean;
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            if (entry.getKey() == null) continue;
            Object val = entry.getValue();
            if (val instanceof String strVal) {
                if ("true".equalsIgnoreCase(strVal.trim())) {
                    val = Boolean.TRUE;
                } else if ("false".equalsIgnoreCase(strVal.trim())) {
                    val = Boolean.FALSE;
                } else {
                    try {
                        if (strVal.trim().matches("-?\\d+(\\.\\d+)?")) {
                            val = strVal.contains(".") ? Double.parseDouble(strVal.trim()) : Long.parseLong(strVal.trim());
                        }
                    } catch (NumberFormatException ignored) {}
                }
            }
            clean.put(entry.getKey(), val);
        }
        return clean;
    }

    private String normalizarExpresion(String expr) {
        return expr
                .replaceAll("(?i)\\bAND\\b", "&&")
                .replaceAll("(?i)\\bOR\\b", "||")
                .replaceAll("(?<![!<>=])=(?!=)", "==");
    }

    private String reescribirIdentificadoresComoVariables(String expr, Map<String, Object> vars) {
        String out = expr;
        for (String key : vars.keySet()) {
            if (key.matches("[a-zA-Z_][a-zA-Z0-9_]*")) {
                // Reemplazar solo fuera de comillas simples/dobles si no tiene '#' delante
                out = out.replaceAll("(?<!['\"#\\.])\\b" + java.util.regex.Pattern.quote(key) + "\\b(?!['\"])", "#" + key);
            }
        }
        return out;
    }
}
