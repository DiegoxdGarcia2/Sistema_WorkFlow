package com.bpm.inteligente.service;

import com.bpm.inteligente.dto.ColaboradorDTO;
import com.bpm.inteligente.dto.SocketMessageDTO;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.io.Serializable;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ColaboracionService {

    private final RedisTemplate<String, Object> redisTemplate;
    private final SimpMessagingTemplate messagingTemplate;

    private static final String ROOM_KEY_PREFIX = "colaboracion:sala:";
    private static final String DOC_ROOM_KEY_PREFIX = "colaboracion:documento:sala:";
    private static final String SESSION_KEY_PREFIX = "colaboracion:sesion:";
    private static final String USER_SESSION_KEY_PREFIX = "colaboracion:usuario-sesion:";

    // Respaldo en memoria para entornos single-instance sin Redis (ej. Cloud Run)
    private final Map<String, Map<String, ColaboradorDTO>> localPoliticaRooms = new ConcurrentHashMap<>();
    private final Map<String, Map<String, ColaboradorDTO>> localDocRooms = new ConcurrentHashMap<>();
    private final Map<String, SessionInfo> localSessions = new ConcurrentHashMap<>();
    private final Map<String, String> localUserSessions = new ConcurrentHashMap<>();

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SessionInfo implements Serializable {
        private String politicaId; // Puede ser politicaId o docId
        private String userId;
        private String roomType; // "POLITICA" o "DOCUMENTO"
    }

    public Set<ColaboradorDTO> joinRoom(String politicaId, ColaboradorDTO colaborador, String sessionId) {
        if (colaborador == null || colaborador.getId() == null) {
            log.warn("joinRoom llamado con colaborador nulo para política {}", politicaId);
            return Set.of();
        }

        localPoliticaRooms
                .computeIfAbsent(politicaId, k -> new ConcurrentHashMap<>())
                .put(colaborador.getId(), colaborador);

        if (sessionId != null) {
            localSessions.put(sessionId, new SessionInfo(politicaId, colaborador.getId(), "POLITICA"));
            localUserSessions.put(colaborador.getId(), sessionId);
        }

        try {
            String roomKey = ROOM_KEY_PREFIX + politicaId;
            redisTemplate.opsForHash().put(roomKey, colaborador.getId(), colaborador);

            if (sessionId != null) {
                redisTemplate.opsForValue().set(SESSION_KEY_PREFIX + sessionId,
                        new SessionInfo(politicaId, colaborador.getId(), "POLITICA"));
                redisTemplate.opsForValue().set(USER_SESSION_KEY_PREFIX + colaborador.getId(), sessionId);
            }
        } catch (Exception e) {
            log.debug("Redis no disponible en joinRoom({}): usando sala en memoria. {}", politicaId, e.getMessage());
        }

        return getColaboradores(politicaId);
    }

    public Set<ColaboradorDTO> leaveRoom(String politicaId, String colaboradorId) {
        Map<String, ColaboradorDTO> localRoom = localPoliticaRooms.get(politicaId);
        if (localRoom != null && colaboradorId != null) {
            localRoom.remove(colaboradorId);
        }
        if (colaboradorId != null) {
            String sid = localUserSessions.remove(colaboradorId);
            if (sid != null) {
                localSessions.remove(sid);
            }
        }

        try {
            String roomKey = ROOM_KEY_PREFIX + politicaId;
            redisTemplate.opsForHash().delete(roomKey, colaboradorId);

            String userSessionKey = USER_SESSION_KEY_PREFIX + colaboradorId;
            Object sessionIdObj = redisTemplate.opsForValue().get(userSessionKey);
            if (sessionIdObj != null) {
                redisTemplate.delete(SESSION_KEY_PREFIX + sessionIdObj.toString());
            }
            redisTemplate.delete(userSessionKey);
        } catch (Exception e) {
            log.debug("Redis no disponible en leaveRoom({}): {}", politicaId, e.getMessage());
        }

        return getColaboradores(politicaId);
    }

    // ── Métodos para Colaboración de Documentos Colaborativos ──

    public Set<ColaboradorDTO> joinDocRoom(String docId, ColaboradorDTO colaborador, String sessionId) {
        if (colaborador == null || colaborador.getId() == null) {
            log.warn("joinDocRoom llamado con colaborador nulo para documento {}", docId);
            return Set.of();
        }

        localDocRooms
                .computeIfAbsent(docId, k -> new ConcurrentHashMap<>())
                .put(colaborador.getId(), colaborador);

        if (sessionId != null) {
            localSessions.put(sessionId, new SessionInfo(docId, colaborador.getId(), "DOCUMENTO"));
            localUserSessions.put(colaborador.getId(), sessionId);
        }

        try {
            String roomKey = DOC_ROOM_KEY_PREFIX + docId;
            redisTemplate.opsForHash().put(roomKey, colaborador.getId(), colaborador);

            if (sessionId != null) {
                redisTemplate.opsForValue().set(SESSION_KEY_PREFIX + sessionId,
                        new SessionInfo(docId, colaborador.getId(), "DOCUMENTO"));
                redisTemplate.opsForValue().set(USER_SESSION_KEY_PREFIX + colaborador.getId(), sessionId);
            }
        } catch (Exception e) {
            log.debug("Redis no disponible en joinDocRoom({}): usando sala en memoria. {}", docId, e.getMessage());
        }

        return getDocColaboradores(docId);
    }

    public Set<ColaboradorDTO> leaveDocRoom(String docId, String colaboradorId) {
        Map<String, ColaboradorDTO> localRoom = localDocRooms.get(docId);
        if (localRoom != null && colaboradorId != null) {
            localRoom.remove(colaboradorId);
        }
        if (colaboradorId != null) {
            String sid = localUserSessions.remove(colaboradorId);
            if (sid != null) {
                localSessions.remove(sid);
            }
        }

        try {
            String roomKey = DOC_ROOM_KEY_PREFIX + docId;
            redisTemplate.opsForHash().delete(roomKey, colaboradorId);

            String userSessionKey = USER_SESSION_KEY_PREFIX + colaboradorId;
            Object sessionIdObj = redisTemplate.opsForValue().get(userSessionKey);
            if (sessionIdObj != null) {
                redisTemplate.delete(SESSION_KEY_PREFIX + sessionIdObj.toString());
            }
            redisTemplate.delete(userSessionKey);
        } catch (Exception e) {
            log.debug("Redis no disponible en leaveDocRoom({}): {}", docId, e.getMessage());
        }

        return getDocColaboradores(docId);
    }

    public Set<ColaboradorDTO> getDocColaboradores(String docId) {
        try {
            String roomKey = DOC_ROOM_KEY_PREFIX + docId;
            Collection<Object> values = redisTemplate.opsForHash().values(roomKey);
            Set<ColaboradorDTO> redisUsers = values.stream()
                    .filter(Objects::nonNull)
                    .map(obj -> (ColaboradorDTO) obj)
                    .collect(Collectors.toSet());
            if (!redisUsers.isEmpty()) {
                return redisUsers;
            }
        } catch (Exception e) {
            log.debug("Redis no disponible en getDocColaboradores({}): {}", docId, e.getMessage());
        }
        Map<String, ColaboradorDTO> localRoom = localDocRooms.get(docId);
        return localRoom != null ? new HashSet<>(localRoom.values()) : Set.of();
    }

    public void publishToDocRoom(String docId, SocketMessageDTO message) {
        try {
            redisTemplate.convertAndSend("websocket:documento:" + docId, message);
        } catch (Exception e) {
            log.debug(
                    "Redis Pub/Sub no disponible para documento '{}'. Retransmitiendo vía WebSocket STOMP directo: {}",
                    docId, e.getMessage());
            messagingTemplate.convertAndSend("/topic/documento/" + docId, message);
        }
    }

    // ─────────────────────────────────────────────────────────

    public void handleDisconnect(String sessionId) {
        SessionInfo info = null;
        try {
            String sessionKey = SESSION_KEY_PREFIX + sessionId;
            Object sessionInfoObj = redisTemplate.opsForValue().get(sessionKey);
            if (sessionInfoObj != null) {
                info = (SessionInfo) sessionInfoObj;
            }
        } catch (Exception e) {
            log.debug("Redis no disponible en handleDisconnect({}): {}", sessionId, e.getMessage());
        }

        SessionInfo localInfo = sessionId != null ? localSessions.remove(sessionId) : null;
        if (info == null) {
            info = localInfo;
        }

        if (info != null) {
            String type = info.getRoomType() != null ? info.getRoomType() : "POLITICA";

            if ("DOCUMENTO".equals(type)) {
                log.info("Limpiando desconexión abrupta: User {} de Documento {}", info.getUserId(),
                        info.getPoliticaId());
                Set<ColaboradorDTO> colaboradores = leaveDocRoom(info.getPoliticaId(), info.getUserId());
                SocketMessageDTO msg = SocketMessageDTO.builder()
                        .type("ROOM_STATE")
                        .payload(colaboradores)
                        .build();
                publishToDocRoom(info.getPoliticaId(), msg);
            } else {
                log.info("Limpiando desconexión abrupta: User {} de Sala {}", info.getUserId(), info.getPoliticaId());
                Set<ColaboradorDTO> colaboradores = leaveRoom(info.getPoliticaId(), info.getUserId());
                SocketMessageDTO msg = SocketMessageDTO.builder()
                        .type("ROOM_STATE")
                        .payload(colaboradores)
                        .build();
                publishToRoom(info.getPoliticaId(), msg);
            }
        }
    }

    public void updateColaboradorStatus(String politicaId, String colaboradorId, String nodoEditandoId) {
        Map<String, ColaboradorDTO> localRoom = localPoliticaRooms.get(politicaId);
        if (localRoom != null && colaboradorId != null) {
            ColaboradorDTO localCol = localRoom.get(colaboradorId);
            if (localCol != null) {
                localCol.setNodoEditandoId(nodoEditandoId);
            }
        }

        try {
            String roomKey = ROOM_KEY_PREFIX + politicaId;
            Object colaboradorObj = redisTemplate.opsForHash().get(roomKey, colaboradorId);
            if (colaboradorObj != null) {
                ColaboradorDTO colaborador = (ColaboradorDTO) colaboradorObj;
                colaborador.setNodoEditandoId(nodoEditandoId);
                redisTemplate.opsForHash().put(roomKey, colaboradorId, colaborador);
            }
        } catch (Exception e) {
            log.debug("Redis no disponible en updateColaboradorStatus({}): {}", politicaId, e.getMessage());
        }
    }

    public Set<ColaboradorDTO> getColaboradores(String politicaId) {
        try {
            String roomKey = ROOM_KEY_PREFIX + politicaId;
            Collection<Object> values = redisTemplate.opsForHash().values(roomKey);
            Set<ColaboradorDTO> redisUsers = values.stream()
                    .filter(Objects::nonNull)
                    .map(obj -> (ColaboradorDTO) obj)
                    .collect(Collectors.toSet());
            if (!redisUsers.isEmpty()) {
                return redisUsers;
            }
        } catch (Exception e) {
            log.debug("Redis no disponible en getColaboradores({}): {}", politicaId, e.getMessage());
        }
        Map<String, ColaboradorDTO> localRoom = localPoliticaRooms.get(politicaId);
        return localRoom != null ? new HashSet<>(localRoom.values()) : Set.of();
    }

    public void publishToRoom(String politicaId, SocketMessageDTO message) {
        try {
            redisTemplate.convertAndSend("websocket:politica:" + politicaId, message);
        } catch (Exception e) {
            log.debug("Redis Pub/Sub no disponible para política '{}'. Retransmitiendo vía WebSocket STOMP directo: {}",
                    politicaId, e.getMessage());
            messagingTemplate.convertAndSend("/topic/politica/" + politicaId, message);
        }
    }
}
