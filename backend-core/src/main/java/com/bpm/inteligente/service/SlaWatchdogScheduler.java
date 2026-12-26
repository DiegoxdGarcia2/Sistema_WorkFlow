package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.Actividad;
import com.bpm.inteligente.domain.PoliticaNegocio;
import com.bpm.inteligente.domain.RegistroActividad;
import com.bpm.inteligente.domain.Tramite;
import com.bpm.inteligente.domain.enums.EstadoRegistro;
import com.bpm.inteligente.repository.PoliticaNegocioRepository;
import com.bpm.inteligente.repository.RegistroActividadRepository;
import com.bpm.inteligente.repository.TramiteRepository;
import com.mongodb.client.result.UpdateResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Watchdog periódico de SLA: detecta tareas que superan el 80% o 100% de su slaMinutos,
 * utiliza bloqueo distribuido, batch loading sin N+1, marca incumplimiento real y escala a administradores.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlaWatchdogScheduler {

    private final RegistroActividadRepository registroRepo;
    private final TramiteRepository tramiteRepo;
    private final PoliticaNegocioRepository politicaRepo;
    private final NotificationService notificationService;

    @Autowired(required = false)
    private DistributedLockService distributedLockService;

    @Autowired(required = false)
    private AuditService auditService;

    @Autowired(required = false)
    private MongoTemplate mongoTemplate;

    @Scheduled(fixedDelay = 300000)
    public void monitorearSlas() {
        Runnable job = this::ejecutarMonitoreoInterno;
        if (distributedLockService != null) {
            distributedLockService.executeWithLock("lock:sla-watchdog", Duration.ofMinutes(4), job);
        } else {
            job.run();
        }
    }

    public void ejecutarMonitoreoInterno() {
        try {
            List<RegistroActividad> activas = registroRepo.findByEstadoIn(
                    List.of(EstadoRegistro.PENDIENTE, EstadoRegistro.EN_PROGRESO));
            if (activas == null || activas.isEmpty()) return;

            Set<String> tramiteIds = new HashSet<>();
            for (RegistroActividad r : activas) {
                if (r.getTramiteId() != null) tramiteIds.add(r.getTramiteId());
            }

            Map<String, Tramite> tramiteMap = new HashMap<>();
            tramiteRepo.findAllById(tramiteIds).forEach(t -> tramiteMap.put(t.getId(), t));

            Set<String> politicaIds = new HashSet<>();
            tramiteMap.values().forEach(t -> {
                if (t.getPoliticaId() != null) politicaIds.add(t.getPoliticaId());
            });

            Map<String, PoliticaNegocio> politicaMap = new HashMap<>();
            politicaRepo.findAllById(politicaIds).forEach(p -> politicaMap.put(p.getId(), p));

            Instant ahora = Instant.now();
            for (RegistroActividad reg : activas) {
                try {
                    Tramite tramite = reg.getTramiteId() != null ? tramiteMap.get(reg.getTramiteId()) : null;
                    PoliticaNegocio politica = tramite != null && tramite.getPoliticaId() != null
                            ? politicaMap.get(tramite.getPoliticaId()) : null;
                    evaluarRegistroConContexto(reg, tramite, politica, ahora);
                } catch (Exception itemEx) {
                    log.warn("Error evaluando SLA de registro {}: {}", reg.getId(), itemEx.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("Watchdog SLA omitido temporalmente: {}", e.getMessage());
        }
    }

    public void evaluarRegistro(RegistroActividad reg, Instant ahora) {
        if (reg.getAsignadoEn() == null || reg.getTramiteId() == null) return;
        Tramite tramite = tramiteRepo.findById(reg.getTramiteId()).orElse(null);
        if (tramite == null) return;
        PoliticaNegocio politica = politicaRepo.findById(tramite.getPoliticaId()).orElse(null);
        evaluarRegistroConContexto(reg, tramite, politica, ahora);
    }

    private void evaluarRegistroConContexto(
            RegistroActividad reg, Tramite tramite, PoliticaNegocio politica, Instant ahora) {
        if (reg.getAsignadoEn() == null || tramite == null || politica == null || politica.getCalles() == null) {
            return;
        }

        Actividad act = politica.getCalles().stream()
                .filter(Objects::nonNull)
                .flatMap(c -> c.getActividades() != null ? c.getActividades().stream() : java.util.stream.Stream.empty())
                .filter(a -> Objects.equals(a.getId(), reg.getActividadId()))
                .findFirst()
                .orElse(null);

        if (act == null || act.getSlaMinutos() == null || act.getSlaMinutos() <= 0) return;

        long minutosTranscurridos = Duration.between(reg.getAsignadoEn(), ahora).toMinutes();
        int sla = act.getSlaMinutos();

        if (minutosTranscurridos >= sla && !reg.isAlertaSla100Emitida()) {
            if (!markSla100Atomic(reg, ahora)) {
                return;
            }

            if (!tramite.isSlaBreached()) {
                markTramiteSlaBreached(tramite);
            }

            notificationService.enviarNotificacionTramite(
                    tramite,
                    "SLA_VENCIDO_ESCALAMIENTO",
                    String.format("⚠️ ESCALAMIENTO SLA: La tarea '%s' superó el límite de %d min (%d min transcurridos).",
                            act.getNombre(), sla, minutosTranscurridos));
            notificationService.enviarAlertaSlaAdministradores(tramite, act.getNombre(), sla, minutosTranscurridos);

            if (auditService != null) {
                auditService.registrar(
                        tramite.getTenantId(),
                        "sla-watchdog",
                        "Watchdog SLA",
                        "SLA_BREACH_ESCALAMIENTO",
                        "RegistroActividad",
                        reg.getId(),
                        String.format("SLA vencido en '%s' (%d/%d min) - escalado a ADMINISTRADORES",
                                act.getNombre(), minutosTranscurridos, sla));
            }
        } else if (minutosTranscurridos >= Math.round(sla * 0.8) && !reg.isAlertaSla80Emitida()) {
            if (!markSla80Atomic(reg)) {
                return;
            }
            notificationService.enviarNotificacionTramite(
                    tramite,
                    "SLA_ALERTA_PREVENTIVA",
                    String.format("⏱️ ALERTA SLA 80%%: La tarea '%s' está próxima a vencer (%d/%d min).",
                            act.getNombre(), minutosTranscurridos, sla));
        }
    }

    private boolean markSla100Atomic(RegistroActividad reg, Instant ahora) {
        if (mongoTemplate != null && reg.getId() != null) {
            Query q = Query.query(Criteria.where("_id").is(reg.getId())
                    .and("estado").in(EstadoRegistro.PENDIENTE, EstadoRegistro.EN_PROGRESO)
                    .and("alertaSla100Emitida").ne(true));
            Update u = new Update()
                    .set("alertaSla100Emitida", true)
                    .set("alertaSla80Emitida", true)
                    .set("slaBreached", true)
                    .set("slaBreachedAt", ahora)
                    .set("escaladoA", "ADMINISTRADORES")
                    .set("cumpleSla", false);
            UpdateResult res = mongoTemplate.updateFirst(q, u, RegistroActividad.class);
            if (res == null || res.getModifiedCount() == 0) {
                return false;
            }
            reg.setAlertaSla100Emitida(true);
            reg.setAlertaSla80Emitida(true);
            reg.setSlaBreached(true);
            reg.setSlaBreachedAt(ahora);
            reg.setEscaladoA("ADMINISTRADORES");
            reg.setCumpleSla(false);
            return true;
        }
        reg.setAlertaSla100Emitida(true);
        reg.setAlertaSla80Emitida(true);
        reg.setSlaBreached(true);
        reg.setSlaBreachedAt(ahora);
        reg.setEscaladoA("ADMINISTRADORES");
        reg.setCumpleSla(false);
        registroRepo.save(reg);
        return true;
    }

    private boolean markSla80Atomic(RegistroActividad reg) {
        if (mongoTemplate != null && reg.getId() != null) {
            Query q = Query.query(Criteria.where("_id").is(reg.getId())
                    .and("estado").in(EstadoRegistro.PENDIENTE, EstadoRegistro.EN_PROGRESO)
                    .and("alertaSla80Emitida").ne(true));
            Update u = new Update().set("alertaSla80Emitida", true);
            UpdateResult res = mongoTemplate.updateFirst(q, u, RegistroActividad.class);
            if (res == null || res.getModifiedCount() == 0) {
                return false;
            }
            reg.setAlertaSla80Emitida(true);
            return true;
        }
        reg.setAlertaSla80Emitida(true);
        registroRepo.save(reg);
        return true;
    }

    private void markTramiteSlaBreached(Tramite tramite) {
        if (mongoTemplate != null && tramite.getId() != null) {
            mongoTemplate.updateFirst(
                    Query.query(Criteria.where("_id").is(tramite.getId()).and("slaBreached").ne(true)),
                    new Update().set("slaBreached", true),
                    Tramite.class);
            tramite.setSlaBreached(true);
            return;
        }
        tramite.setSlaBreached(true);
        tramiteRepo.save(tramite);
    }
}
