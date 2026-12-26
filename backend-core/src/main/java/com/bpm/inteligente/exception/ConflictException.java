package com.bpm.inteligente.exception;

/**
 * Excepción de conflicto de concurrencia / estado (HTTP 409).
 */
public class ConflictException extends RuntimeException {
    public ConflictException(String message) {
        super(message);
    }
}
