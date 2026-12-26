package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.AuditLog;
import com.bpm.inteligente.domain.Usuario;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.repository.AuditLogRepository;
import com.bpm.inteligente.util.FileMediaUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    public static final String GENESIS_HASH = "0000000000000000000000000000000000000000000000000000000000000000";

    private final AuditLogRepository repo;
    private final MongoTemplate mongoTemplate;
    private final ConcurrentHashMap<String, ReentrantLock> tenantLocks = new ConcurrentHashMap<>();

    public void registrar(String tenantId, String usuarioId, String usuarioNombre,
                          String accion, String entidad, String entidadId, String detalle) {
        String lockKey = tenantId != null ? tenantId : "__global__";
        ReentrantLock localLock = tenantLocks.computeIfAbsent(lockKey, k -> new ReentrantLock());
        localLock.lock();
        String leaseOwner = UUID.randomUUID().toString();
        boolean mongoLeaseAcquired = false;
        try {
            mongoLeaseAcquired = acquireChainLease(lockKey, leaseOwner);
            Instant ts = Instant.now().truncatedTo(ChronoUnit.MILLIS);

            long nextSeq = 1L;
            String prevHash = GENESIS_HASH;
            boolean resolvedFromHead = false;

            if (mongoTemplate != null && tenantId != null) {
                try {
                    Map<?, ?> head = mongoTemplate.findOne(
                            Query.query(Criteria.where("_id").is(tenantId)),
                            Map.class,
                            "audit_chain_heads"
                    );
                    if (head != null && head.get("sequenceNumber") instanceof Number seqNum && head.get("lastHash") != null) {
                        nextSeq = seqNum.longValue() + 1L;
                        prevHash = String.valueOf(head.get("lastHash"));
                        resolvedFromHead = true;
                    }
                } catch (Exception ignored) {}
            }

            if (!resolvedFromHead && tenantId != null) {
                Optional<AuditLog> ultimoOpt = repo.findFirstByTenantIdAndCurrentHashIsNotNullOrderBySequenceNumberDescTimestampDesc(tenantId);
                nextSeq = ultimoOpt.map(u -> (u.getSequenceNumber() != null ? u.getSequenceNumber() : 0L) + 1L).orElse(1L);
                prevHash = ultimoOpt.map(AuditLog::getCurrentHash).orElse(GENESIS_HASH);
            }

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

            if (mongoTemplate != null && tenantId != null) {
                try {
                    mongoTemplate.upsert(
                            Query.query(Criteria.where("_id").is(tenantId)),
                            new Update().set("sequenceNumber", nextSeq).set("lastHash", currentHash),
                            "audit_chain_heads"
                    );
                } catch (Exception ignored) {}
            }
        } finally {
            if (mongoLeaseAcquired) {
                releaseChainLease(lockKey, leaseOwner);
            }
            localLock.unlock();
        }
    }

    private boolean acquireChainLease(String lockKey, String owner) {
        if (mongoTemplate == null) return false;
        Instant now = Instant.now();
        Instant expires = now.plusSeconds(5);
        for (int attempt = 0; attempt < 20; attempt++) {
            try {
                Query q = Query.query(new Criteria().andOperator(
                        Criteria.where("_id").is("lease:" + lockKey),
                        new Criteria().orOperator(
                                Criteria.where("expiresAt").lte(now),
                                Criteria.where("expiresAt").is(null)
                        )
                ));
                Update u = new Update()
                        .set("_id", "lease:" + lockKey)
                        .set("owner", owner)
                        .set("expiresAt", expires);
                Map<?, ?> res = mongoTemplate.findAndModify(
                        q, u, FindAndModifyOptions.options().upsert(true).returnNew(true), Map.class, "audit_chain_heads");
                if (res == null) {
                    return false; // mocked MongoTemplate returns null -> fall back cleanly
                }
                if (owner.equals(res.get("owner"))) {
                    return true;
                }
            } catch (Exception e) {
                return false;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return false;
            }
            now = Instant.now();
            expires = now.plusSeconds(5);
        }
        return false;
    }

    private void releaseChainLease(String lockKey, String owner) {
        if (mongoTemplate == null) return;
        try {
            mongoTemplate.remove(
                    Query.query(Criteria.where("_id").is("lease:" + lockKey).and("owner").is(owner)),
                    "audit_chain_heads");
        } catch (Exception ignored) {}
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
            String safePattern = Pattern.quote(usuarioNombre.trim());
            Query userSearchQuery = new Query();
            userSearchQuery.addCriteria(Criteria.where("tenantId").is(tenantId));
            userSearchQuery.addCriteria(new Criteria().orOperator(
                Criteria.where("email").regex(safePattern, "i"),
                Criteria.where("nombre").regex(safePattern, "i"),
                Criteria.where("apellido").regex(safePattern, "i")
            ));
            List<Usuario> foundUsers = mongoTemplate.find(userSearchQuery, Usuario.class);
            List<String> resolvedUserIds = foundUsers.stream().map(Usuario::getId).toList();

            Criteria nameCriteria = Criteria.where("usuarioNombre").regex(safePattern, "i");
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
