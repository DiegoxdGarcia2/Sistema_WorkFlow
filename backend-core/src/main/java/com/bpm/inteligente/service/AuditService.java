package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.AuditLog;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.repository.AuditLogRepository;
import com.bpm.inteligente.util.FileMediaUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    public static final String GENESIS_HASH = "0000000000000000000000000000000000000000000000000000000000000000";

    private final AuditLogRepository repo;
    private final MongoTemplate mongoTemplate;

    public void registrar(String tenantId, String usuarioId, String usuarioNombre,
                          String accion, String entidad, String entidadId, String detalle) {
        Instant ts = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Optional<AuditLog> ultimoOpt = tenantId != null
                ? repo.findFirstByTenantIdAndCurrentHashIsNotNullOrderBySequenceNumberDescTimestampDesc(tenantId)
                : Optional.empty();

        long nextSeq = ultimoOpt.map(u -> (u.getSequenceNumber() != null ? u.getSequenceNumber() : 0L) + 1L).orElse(1L);
        String prevHash = ultimoOpt.map(AuditLog::getCurrentHash).orElse(GENESIS_HASH);
        String currentHash = calcularHashBloque(nextSeq, prevHash, tenantId, usuarioId, accion, entidad, entidadId, detalle, ts);

        repo.save(AuditLog.builder()
                .id(UUID.randomUUID().toString())
                .tenantId(tenantId)
                .usuarioId(usuarioId)
                .usuarioNombre(usuarioNombre)
                .accion(accion)
                .entidad(entidad)
                .entidadId(entidadId)
                .detalle(detalle)
                .sequenceNumber(nextSeq)
                .prevHash(prevHash)
                .currentHash(currentHash)
                .timestamp(ts)
                .build());
    }

    public String calcularHashBloque(
            Long sequenceNumber,
            String prevHash,
            String tenantId,
            String usuarioId,
            String accion,
            String entidad,
            String entidadId,
            String detalle,
            Instant timestamp) {
        String payload = String.join("|",
                String.valueOf(sequenceNumber != null ? sequenceNumber : 0L),
                prevHash != null ? prevHash : GENESIS_HASH,
                tenantId != null ? tenantId : "",
                usuarioId != null ? usuarioId : "",
                accion != null ? accion : "",
                entidad != null ? entidad : "",
                entidadId != null ? entidadId : "",
                detalle != null ? detalle : "",
                String.valueOf(timestamp != null ? timestamp.toEpochMilli() : 0L)
        );
        return FileMediaUtils.sha256Hex(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public Map<String, Object> verificarIntegridadCadena(String tenantId) {
        List<AuditLog> chain = repo.findByTenantIdAndCurrentHashIsNotNullOrderBySequenceNumberAsc(tenantId);
        List<AuditLog> todos = repo.findByTenantIdOrderByTimestampDesc(tenantId);
        long legacyCount = Math.max(0L, (todos != null ? todos.size() : 0L) - (chain != null ? chain.size() : 0L));

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("tenantId", tenantId);
        res.put("genesisHash", GENESIS_HASH);
        res.put("legacyRecordsCount", legacyCount);

        if (chain == null || chain.isEmpty()) {
            res.put("valid", true);
            res.put("totalBlocks", 0);
            res.put("lastBlockHash", GENESIS_HASH);
            res.put("message", "No hay bloques encadenados aún; la cadena génesis está lista.");
            return res;
        }

        String expectedPrev = GENESIS_HASH;
        for (AuditLog block : chain) {
            if (!expectedPrev.equals(block.getPrevHash())) {
                res.put("valid", false);
                res.put("totalBlocks", chain.size());
                res.put("brokenAtSequence", block.getSequenceNumber());
                res.put("brokenAtId", block.getId());
                res.put("message", "Ruptura de enlace prevHash en bloque #" + block.getSequenceNumber());
                return res;
            }
            Instant ts = block.getTimestamp() != null ? block.getTimestamp().truncatedTo(ChronoUnit.MILLIS) : Instant.EPOCH;
            String expectedHash = calcularHashBloque(
                    block.getSequenceNumber(), block.getPrevHash(), block.getTenantId(),
                    block.getUsuarioId(), block.getAccion(), block.getEntidad(),
                    block.getEntidadId(), block.getDetalle(), ts);
            if (!expectedHash.equals(block.getCurrentHash())) {
                res.put("valid", false);
                res.put("totalBlocks", chain.size());
                res.put("brokenAtSequence", block.getSequenceNumber());
                res.put("brokenAtId", block.getId());
                res.put("message", "Alteración de contenido detectada (hash SHA-256 no coincide) en bloque #" + block.getSequenceNumber());
                return res;
            }
            expectedPrev = block.getCurrentHash();
        }

        res.put("valid", true);
        res.put("totalBlocks", chain.size());
        res.put("lastBlockHash", expectedPrev);
        res.put("message", "Integridad criptográfica verificada: " + chain.size() + " bloques SHA-256 intactos.");
        return res;
    }

    public List<AuditLog> listarPorTenant(String tenantId) {
        return listarPorTenant(tenantId, null, null, null, null, null, null, null);
    }

    public List<AuditLog> listarPorTenant(String tenantId, String usuarioNombre, String accion, String fechaInicio, String fechaFin,
                                          String cargo, String departamentoId, String rol) {
        Query query = new Query();
        query.addCriteria(Criteria.where("tenantId").is(tenantId));

        // Filtro indirecto por atributos de Usuario (Cargo, Departamento, Rol)
        List<String> userIds = null;
        if ((cargo != null && !cargo.trim().isEmpty()) || 
            (departamentoId != null && !departamentoId.trim().isEmpty()) || 
            (rol != null && !rol.trim().isEmpty())) {
            
            Query userQuery = new Query();
            userQuery.addCriteria(Criteria.where("tenantId").is(tenantId));
            
            if (cargo != null && !cargo.trim().isEmpty()) {
                userQuery.addCriteria(Criteria.where("cargo").is(cargo));
            }
            if (departamentoId != null && !departamentoId.trim().isEmpty()) {
                userQuery.addCriteria(Criteria.where("departamentoId").is(departamentoId));
            }
            if (rol != null && !rol.trim().isEmpty()) {
                try {
                    RolUsuario rolEnum = RolUsuario.valueOf(rol.toUpperCase().trim());
                    userQuery.addCriteria(Criteria.where("rol").is(rolEnum));
                } catch (Exception e) {
                    log.warn("Rol inválido para filtrado: {}", rol);
                    return new ArrayList<>();
                }
            }
            
            List<Usuario> matchingUsers = mongoTemplate.find(userQuery, Usuario.class);
            userIds = matchingUsers.stream().map(Usuario::getId).toList();
            
            if (userIds.isEmpty()) {
                return new ArrayList<>();
            }
        }

        if (userIds != null) {
            query.addCriteria(Criteria.where("usuarioId").in(userIds));
        }

        if (usuarioNombre != null && !usuarioNombre.trim().isEmpty()) {
            Query userSearchQuery = new Query();
            userSearchQuery.addCriteria(Criteria.where("tenantId").is(tenantId));
            userSearchQuery.addCriteria(new Criteria().orOperator(
                Criteria.where("email").regex(usuarioNombre.trim(), "i"),
                Criteria.where("nombre").regex(usuarioNombre.trim(), "i"),
                Criteria.where("apellido").regex(usuarioNombre.trim(), "i")
            ));
            List<Usuario> foundUsers = mongoTemplate.find(userSearchQuery, Usuario.class);
            List<String> resolvedUserIds = foundUsers.stream().map(Usuario::getId).toList();

            Criteria nameCriteria = Criteria.where("usuarioNombre").regex(usuarioNombre.trim(), "i");
            if (!resolvedUserIds.isEmpty()) {
                query.addCriteria(new Criteria().orOperator(
                    nameCriteria,
                    Criteria.where("usuarioId").in(resolvedUserIds)
                ));
            } else {
                query.addCriteria(nameCriteria);
            }
        }
        if (accion != null && !accion.trim().isEmpty()) {
            query.addCriteria(Criteria.where("accion").is(accion.toUpperCase().trim()));
        }

        if (fechaInicio != null && !fechaInicio.trim().isEmpty()) {
            try {
                Instant start = Instant.parse(fechaInicio);
                if (fechaFin != null && !fechaFin.trim().isEmpty()) {
                    Instant end = Instant.parse(fechaFin);
                    query.addCriteria(Criteria.where("timestamp").gte(start).lte(end));
                } else {
                    query.addCriteria(Criteria.where("timestamp").gte(start));
                }
            } catch (Exception e) {
                log.warn("Error parseando fechaInicio: {}", fechaInicio, e);
            }
        } else if (fechaFin != null && !fechaFin.trim().isEmpty()) {
            try {
                Instant end = Instant.parse(fechaFin);
                query.addCriteria(Criteria.where("timestamp").lte(end));
            } catch (Exception e) {
                log.warn("Error parseando fechaFin: {}", fechaFin, e);
            }
        }

        query.with(Sort.by(Sort.Direction.DESC, "timestamp"));
        return mongoTemplate.find(query, AuditLog.class);
    }
}
