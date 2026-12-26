package com.bpm.inteligente.domain;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "audit_log")
@CompoundIndex(name = "idx_audit_tenant_ts", def = "{'tenantId': 1, 'timestamp': -1}")
@CompoundIndex(name = "idx_audit_tenant_seq", def = "{'tenantId': 1, 'sequenceNumber': -1}")
@CompoundIndex(name = "idx_audit_entidad", def = "{'entidad': 1, 'entidadId': 1, 'timestamp': -1}")
public class AuditLog {

    @Id
    private String id;
    private String tenantId;
    private String usuarioId;
    private String usuarioNombre;
    private String accion;
    private String entidad;
    private String entidadId;
    private String detalle;

    /** Campos criptográficos de cadena inmutable Hash-Chain (SHA-256) */
    private Long sequenceNumber;
    private String prevHash;
    private String currentHash;

    @Builder.Default
    private Instant timestamp = Instant.now();
}
