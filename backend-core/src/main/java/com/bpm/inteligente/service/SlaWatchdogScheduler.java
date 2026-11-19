package com.bpm.inteligente.service;

import com.bpm.inteligente.domain.Actividad;
import com.bpm.inteligente.domain.PoliticaNegocio;
import com.bpm.inteligente.domain.RegistroActividad;
import com.bpm.inteligente.domain.Tramite;
import com.bpm.inteligente.domain.enums.EstadoRegistro;
import com.bpm.inteligente.repository.PoliticaNegocioRepository;
import com.bpm.inteligente.repository.RegistroActividadRepository;
import com.bpm.inteligente.repository.TramiteRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Watchdog periódico de SLA: detecta tareas que superan el 80% o 100% de su slaMinutos
 * y emite notificaciones preventivas o de escalamiento automático.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlaWatchdogScheduler {

    private final RegistroActividadRepository registroRepo;
    private final TramiteRepository tramiteRepo;
    private final PoliticaNegocioRepository politicaRepo;
    private final NotificationService notificationService;

    @Scheduled(fixedDelay = 300000)
    public void monitorearSlas() {
        try {
            List<RegistroActividad> activas = registroRepo.findByEstadoIn(
                    List.of(EstadoRegistro.PENDIENTE, EstadoRegistro.EN_PROGRESO));
            if (activas == null || activas.isEmpty()) return;

            Instant ahora = Instant.now();
            for (RegistroActividad reg : activas) {
                evaluarRegistro(reg, ahora);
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
        if (politica == null || politica.getCalles() == null) return;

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
            reg.setAlertaSla100Emitida(true);
            reg.setAlertaSla80Emitida(true);
            registroRepo.save(reg);
            notificationService.enviarNotificacionTramite(
                    tramite,
                    "SLA_VENCIDO_ESCALAMIENTO",
                    String.format("⚠️ ESCALAMIENTO SLA: La tarea '%s' superó el límite de %d min (%d min transcurridos).",
                            act.getNombre(), sla, minutosTranscurridos));
        } else if (minutosTranscurridos >= Math.round(sla * 0.8) && !reg.isAlertaSla80Emitida()) {
            reg.setAlertaSla80Emitida(true);
            registroRepo.save(reg);
            notificationService.enviarNotificacionTramite(
                    tramite,
                    "SLA_ALERTA_PREVENTIVA",
                    String.format("⏱️ ALERTA SLA 80%%: La tarea '%s' está próxima a vencer (%d/%d min).",
                            act.getNombre(), minutosTranscurridos, sla));
        }
    }
}
