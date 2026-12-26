package com.bpm.inteligente.exception;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleMethodArgNotValid(
            MethodArgumentNotValidException ex, HttpServletRequest req) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError fe : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.putIfAbsent(fe.getField(), fe.getDefaultMessage() != null ? fe.getDefaultMessage() : "Valor inválido");
        }
        return build(HttpStatus.BAD_REQUEST, "Bad Request", "Error de validación en los datos enviados.", req, fieldErrors, null);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Map<String, Object>> handleConstraintViolation(
            ConstraintViolationException ex, HttpServletRequest req) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        ex.getConstraintViolations().forEach(cv ->
                fieldErrors.putIfAbsent(cv.getPropertyPath().toString(), cv.getMessage()));
        return build(HttpStatus.BAD_REQUEST, "Bad Request", "Parámetros inválidos.", req, fieldErrors, null);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, IllegalArgumentException.class})
    public ResponseEntity<Map<String, Object>> handleBadInput(Exception ex, HttpServletRequest req) {
        String msg = ex instanceof IllegalArgumentException && ex.getMessage() != null
                ? ex.getMessage()
                : "Formato de solicitud inválido o JSON mal formado.";
        return build(HttpStatus.BAD_REQUEST, "Bad Request", msg, req, null, null);
    }

    @ExceptionHandler(BusinessRuleException.class)
    public ResponseEntity<Map<String, Object>> handleBusiness(BusinessRuleException ex, HttpServletRequest req) {
        log.warn("Regla de negocio violada en {}: {}", req != null ? req.getRequestURI() : "", ex.getMessage());
        return build(HttpStatus.BAD_REQUEST, "Business Rule Violation", ex.getMessage(), req, null, null);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<Map<String, Object>> handleAuth(AuthenticationException ex, HttpServletRequest req) {
        log.warn("Fallo de autenticación en {}: {}", req != null ? req.getRequestURI() : "", ex.getMessage());
        return build(HttpStatus.UNAUTHORIZED, "Unauthorized", "Credenciales inválidas o sesión expirada.", req, null, null);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleAccessDenied(AccessDeniedException ex, HttpServletRequest req) {
        log.warn("Acceso denegado en {}: {}", req != null ? req.getRequestURI() : "", ex.getMessage());
        return build(HttpStatus.FORBIDDEN, "Forbidden", "No tiene permisos para realizar esta acción.", req, null, null);
    }

    @ExceptionHandler({ResourceNotFoundException.class, NoSuchElementException.class})
    public ResponseEntity<Map<String, Object>> handleNotFound(Exception ex, HttpServletRequest req) {
        String msg = ex.getMessage() != null ? ex.getMessage() : "Recurso no encontrado.";
        log.warn("Recurso no encontrado en {}: {}", req != null ? req.getRequestURI() : "", msg);
        return build(HttpStatus.NOT_FOUND, "Not Found", msg, req, null, null);
    }

    @ExceptionHandler({ConflictException.class, OptimisticLockingFailureException.class, DuplicateKeyException.class})
    public ResponseEntity<Map<String, Object>> handleConflict(Exception ex, HttpServletRequest req) {
        String msg = ex instanceof ConflictException && ex.getMessage() != null
                ? ex.getMessage()
                : "Conflicto de concurrencia o registro duplicado. Intenta nuevamente.";
        log.warn("Conflicto en {}: {}", req != null ? req.getRequestURI() : "", ex.getMessage());
        return build(HttpStatus.CONFLICT, "Conflict", msg, req, null, null);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleMaxUpload(MaxUploadSizeExceededException ex, HttpServletRequest req) {
        return build(HttpStatus.PAYLOAD_TOO_LARGE, "Payload Too Large",
                "El archivo supera el límite máximo permitido de 100 MB.", req, null, null);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleResponseStatus(ResponseStatusException ex, HttpServletRequest req) {
        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        if (status == null) status = HttpStatus.INTERNAL_SERVER_ERROR;
        String msg = ex.getReason() != null ? ex.getReason() : status.getReasonPhrase();
        return build(status, status.getReasonPhrase(), msg, req, null, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleAll(Exception ex, HttpServletRequest req) {
        String errorId = UUID.randomUUID().toString();
        log.error("Error interno inesperado [errorId={}] en {}: {}",
                errorId, req != null ? req.getRequestURI() : "", ex.getMessage(), ex);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "Internal Server Error",
                "Error interno del servidor. Referencia: " + errorId, req, null, errorId);
    }

    private ResponseEntity<Map<String, Object>> build(
            HttpStatus status,
            String error,
            String message,
            HttpServletRequest req,
            Map<String, String> fieldErrors,
            String errorId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", status.value());
        body.put("error", error);
        body.put("message", message != null ? message : error);
        if (req != null) {
            body.put("path", req.getRequestURI());
        }
        if (fieldErrors != null && !fieldErrors.isEmpty()) {
            body.put("fieldErrors", fieldErrors);
        }
        if (errorId != null) {
            body.put("errorId", errorId);
        }
        return ResponseEntity.status(status).body(body);
    }
}
