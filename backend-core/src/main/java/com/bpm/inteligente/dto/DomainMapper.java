package com.bpm.inteligente.dto;

import com.bpm.inteligente.domain.PoliticaNegocio;
import com.bpm.inteligente.domain.RegistroActividad;
import com.bpm.inteligente.domain.Tramite;

/**
 * Mapper estático entre entidades de dominio y DTOs.
 * No se expone el dominio directamente al frontend.
 */
public final class DomainMapper {

    private DomainMapper() {}

    public static PoliticaNegocio toDomain(PoliticaDTO dto) {
        return PoliticaNegocio.builder()
                .id(dto.getId())
                .tenantId(dto.getTenantId())
                .proyectoId(dto.getProyectoId())
                .nombre(dto.getNombre())
                .descripcion(dto.getDescripcion())
                .version(dto.getVersion())
                .estaActiva(dto.isEstaActiva())
                .calles(dto.getCalles())
                .transiciones(dto.getTransiciones())
                .requisitosIniciales(dto.getRequisitosIniciales())
                .build();
    }

    public static PoliticaDTO toDTO(PoliticaNegocio entity) {
        return PoliticaDTO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .proyectoId(entity.getProyectoId())
                .nombre(entity.getNombre())
                .descripcion(entity.getDescripcion())
                .version(entity.getVersion())
                .estaActiva(entity.isEstaActiva())
                .calles(entity.getCalles())
                .transiciones(entity.getTransiciones())
                .requisitosIniciales(entity.getRequisitosIniciales())
                .creadoPor(entity.getCreadoPor())
                .creadoEn(entity.getCreadoEn())
                .modificadoPor(entity.getModificadoPor())
                .actualizadoEn(entity.getActualizadoEn())
                .build();
    }

    public static TramiteDTO toDTO(Tramite entity, String politicaNombre) {
        return TramiteDTO.builder()
                .id(entity.getId())
                .politicaId(entity.getPoliticaId())
                .politicaNombre(politicaNombre)
                .tenantId(entity.getTenantId())
                .estado(entity.getEstado())
                .creadoPor(entity.getCreadoPor())
                .iniciadoEn(entity.getIniciadoEn())
                .modificadoPor(entity.getModificadoPor())
                .actualizadoEn(entity.getActualizadoEn())
                .finalizadoEn(entity.getFinalizadoEn())
                .clienteId(entity.getClienteId())
                .clienteNombre(entity.getClienteNombre())
                .documentoCliente(entity.getDocumentoCliente())
                .build();
    }


    public static RegistroActividadDTO toDTO(RegistroActividad entity, String actividadNombre, String clienteNombre, String politicaId, java.util.List<String> documentosRequeridos) {
        return toDTO(entity, actividadNombre, clienteNombre, politicaId, documentosRequeridos, false);
    }

    public static RegistroActividadDTO toDTO(RegistroActividad entity, String actividadNombre, String clienteNombre, String politicaId, java.util.List<String> documentosRequeridos, boolean requiereFirma) {
        return RegistroActividadDTO.builder()
                .id(entity.getId())
                .tramiteId(entity.getTramiteId())
                .actividadId(entity.getActividadId())
                .actividadNombre(actividadNombre)
                .ejecutadoPor(entity.getEjecutadoPor())
                .estado(entity.getEstado())
                .esquemaFormulario(entity.getEsquemaFormulario())
                .datosFormulario(entity.getDatosFormulario())
                .archivos(entity.getArchivos())
                .notas(entity.getNotas())
                .asignadoEn(entity.getAsignadoEn())
                .completadoEn(entity.getCompletadoEn())
                .clienteNombre(clienteNombre)
                .politicaId(politicaId)
                .requiereFirmaElectronica(requiereFirma)
                .firmaElectronicaDataUrl(entity.getFirmaElectronicaDataUrl())
                .firmanteNombre(entity.getFirmanteNombre())
                .firmadoEn(entity.getFirmadoEn())
                .hashFirma(entity.getHashFirma())
                .razonamientoAgenteIa(entity.getRazonamientoAgenteIa())
                .alertaSla80Emitida(entity.isAlertaSla80Emitida())
                .alertaSla100Emitida(entity.isAlertaSla100Emitida())
                .documentosRequeridos(documentosRequeridos != null ? documentosRequeridos : new java.util.ArrayList<>())
                .build();
    }

    public static TenantDTO toDTO(com.bpm.inteligente.domain.Tenant entity) {
        return TenantDTO.builder()
                .id(entity.getId())
                .nombre(entity.getNombre())
                .nit(entity.getNit())
                .direccion(entity.getDireccion())
                .industria(entity.getIndustria())
                .sitioWeb(entity.getSitioWeb())
                .telefonoInstitucional(entity.getTelefonoInstitucional())
                .emailContacto(entity.getEmailContacto())
                .logoUrl(entity.getLogoUrl())
                .lema(entity.getLema())
                .planSuscripcion(entity.getPlanEfectivo())
                .estadoSuscripcion(entity.getEstadoSuscripcionEfectivo())
                .intervaloFacturacion(entity.getIntervaloFacturacion() != null ? entity.getIntervaloFacturacion() : "MONTH")
                .monedaPreferida(entity.getMonedaPreferida() != null ? entity.getMonedaPreferida() : "USD")
                .fechaFinPeriodoActual(entity.getFechaFinPeriodoActual())
                .cancelarAlFinalizarPeriodo(entity.isCancelarAlFinalizarPeriodo())
                .limiteUsuarios(entity.getLimiteUsuariosEfectivo())
                .limitePoliticasActivas(entity.getLimitePoliticasActivasEfectivo())
                .limiteTramitesMes(entity.getLimiteTramitesMesEfectivo())
                .limiteStorageBytes(entity.getLimiteStorageBytesEfectivo())
                .creadoEn(entity.getCreadoEn())
                .build();
    }
}
