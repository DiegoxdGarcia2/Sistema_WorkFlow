package com.bpm.inteligente.domain;

import com.bpm.inteligente.domain.enums.AccionDocumento;
import com.bpm.inteligente.domain.enums.RolUsuario;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "documentos_versionado")
@CompoundIndex(name = "idx_doc_tenant_estado", def = "{'tenantId': 1, 'estado': 1}")
@CompoundIndex(name = "idx_doc_tramite_estado", def = "{'tramiteId': 1, 'estado': 1}")
@CompoundIndex(name = "idx_doc_sha256", def = "{'historial.sha256Hash': 1}")
public class DocumentoVersionado {

    @Id
    private String id;

    @Indexed
    private String tramiteId;

    @Indexed
    private String tenantId;

    private String nombreOriginal;

    private String tipoMime;

    private Long tamanoBytes;

    @Builder.Default
    private String clasificacion = "GENERAL"; // GENERAL, CONFIDENCIAL, CONTRATO

    private String origen; // SUBIDA_TRAMITE, ONLYOFFICE, COMPILACION_BORRADOR, REPOSITORIO

    private String creadoPorUsuarioId;

    private String departamentoOrigenId;

    private int versionActual;

    @Builder.Default
    private List<Revision> historial = new ArrayList<>();

    @Builder.Default
    private List<PermisoDocumento> permisos = new ArrayList<>();

    @Builder.Default
    private String estado = "ACTIVO"; // ACTIVO, ELIMINADO

    private Instant creadoEn;
    private Instant actualizadoEn;

    private String activeSessionKey;
    private String lastForcesaveS3Key;
    private Instant lastForcesaveAt;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Revision {
        private int version;
        private String s3Key;
        private String s3Url;
        private AccionDocumento accion;
        private String usuarioId;
        private String usuarioNombre;
        private RolUsuario rolUsuario;
        private Instant timestamp;
        private String sha256Hash;
    }
}
