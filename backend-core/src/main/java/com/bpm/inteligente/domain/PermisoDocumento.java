package com.bpm.inteligente.domain;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Regla granular de control de acceso (ACL) asociada a un {@link DocumentoVersionado}.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PermisoDocumento {

    /** ID del usuario, nombre del rol (ej. FUNCIONARIO) o ID del departamento. */
    private String sujetoId;

    /** Tipo de sujeto: USER, ROLE, DEPARTMENT. */
    private String tipoSujeto;

    /** Nivel de acceso otorgado: READ, WRITE, ADMIN. */
    private String nivel;
}
