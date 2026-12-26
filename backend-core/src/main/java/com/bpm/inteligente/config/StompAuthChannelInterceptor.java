package com.bpm.inteligente.config;

import com.bpm.inteligente.domain.*;
import com.bpm.inteligente.domain.enums.RolUsuario;
import com.bpm.inteligente.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.NonNull;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.stereotype.Component;

import java.security.Principal;
import java.util.Objects;

/**
 * Interceptor STOMP para validar JWT en CONNECT y aislamiento multi-tenant en SUBSCRIBE/SEND.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private final JwtService jwtService;
    private final UserDetailsService userDetailsService;

    @Autowired(required = false)
    private PoliticaNegocioRepository politicaRepo;

    @Autowired(required = false)
    private ClienteRepository clienteRepo;

    @Autowired(required = false)
    private DocumentoVersionadoRepository documentoRepo;

    @Autowired(required = false)
    private TramiteRepository tramiteRepo;

    @Autowired(required = false)
    private DocumentoColaborativoRepository colaborativoRepo;

    @Override
    public Message<?> preSend(@NonNull Message<?> message, @NonNull MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            return message;
        }

        if (StompCommand.CONNECT.equals(accessor.getCommand())) {
            String auth = accessor.getFirstNativeHeader("Authorization");
            if (auth == null || !auth.startsWith("Bearer ")) {
                throw new AccessDeniedException("Token JWT requerido para conexión WebSocket STOMP.");
            }
            String token = auth.substring(7).trim();
            String email = jwtService.extractUsername(token);
            if (email == null) {
                throw new AccessDeniedException("Token JWT WebSocket inválido.");
            }
            UserDetails ud = userDetailsService.loadUserByUsername(email);
            if (!jwtService.isTokenValid(token, ud.getUsername())) {
                throw new AccessDeniedException("Token JWT WebSocket expirado o inválido.");
            }
            UsernamePasswordAuthenticationToken authToken =
                    new UsernamePasswordAuthenticationToken(ud, null, ud.getAuthorities());
            accessor.setUser(authToken);
        } else if (StompCommand.SUBSCRIBE.equals(accessor.getCommand()) || StompCommand.SEND.equals(accessor.getCommand())) {
            Principal principal = accessor.getUser();
            if (!(principal instanceof UsernamePasswordAuthenticationToken authToken)
                    || !(authToken.getPrincipal() instanceof Usuario usuario)) {
                throw new AccessDeniedException("Sesión STOMP no autenticada.");
            }
            String dest = accessor.getDestination();
            if (dest != null) {
                validarAccesoDestino(dest, usuario);
            }
        }
        return message;
    }

    private void validarAccesoDestino(String dest, Usuario usuario) {
        if (dest.startsWith("/topic/politica/")) {
            if (usuario.getRol() == RolUsuario.CLIENTE) {
                throw new AccessDeniedException("Clientes no pueden acceder a salas de diseño de políticas.");
            }
            String rest = dest.substring("/topic/politica/".length());
            String politicaId = rest.contains("/") ? rest.substring(0, rest.indexOf('/')) : rest;
            if (politicaRepo != null && !politicaId.isBlank()) {
                PoliticaNegocio pol = politicaRepo.findById(politicaId).orElse(null);
                if (pol != null && !Objects.equals(pol.getTenantId(), usuario.getTenantId())) {
                    throw new AccessDeniedException("Acceso STOMP denegado: Política de otro tenant.");
                }
            }
        } else if (dest.startsWith("/topic/tramite/cliente/")) {
            String clienteId = dest.substring("/topic/tramite/cliente/".length());
            if (usuario.getRol() == RolUsuario.CLIENTE && !Objects.equals(usuario.getClienteId(), clienteId)) {
                throw new AccessDeniedException("Acceso STOMP denegado: Canal de otro cliente.");
            }
            if (clienteRepo != null && !clienteId.isBlank()) {
                Cliente cli = clienteRepo.findById(clienteId).orElse(null);
                if (cli != null && !Objects.equals(cli.getTenantId(), usuario.getTenantId())) {
                    throw new AccessDeniedException("Acceso STOMP denegado: Cliente de otro tenant.");
                }
            }
        } else if (dest.startsWith("/topic/documento/") || dest.startsWith("/app/documento/")) {
            String prefix = dest.startsWith("/topic/documento/") ? "/topic/documento/" : "/app/documento/";
            String rest = dest.substring(prefix.length());
            String docId = rest.contains("/") ? rest.substring(0, rest.indexOf('/')) : rest;
            validarTenantDocumentoRoom(docId, usuario);
        } else if (dest.startsWith("/topic/tenant/")) {
            String rest = dest.substring("/topic/tenant/".length());
            String tid = rest.contains("/") ? rest.substring(0, rest.indexOf('/')) : rest;
            if (!Objects.equals(tid, usuario.getTenantId())) {
                throw new AccessDeniedException("Acceso STOMP denegado: Canal de otro tenant.");
            }
        }
    }

    private void validarTenantDocumentoRoom(String docId, Usuario usuario) {
        if (docId == null || docId.isBlank()) return;
        if (documentoRepo != null) {
            DocumentoVersionado dv = documentoRepo.findById(docId).orElse(null);
            if (dv != null) {
                if (!Objects.equals(dv.getTenantId(), usuario.getTenantId())) {
                    throw new AccessDeniedException("Acceso STOMP denegado: Documento de otro tenant.");
                }
                return;
            }
        }
        if (tramiteRepo != null) {
            Tramite tr = tramiteRepo.findById(docId).orElse(null);
            if (tr != null) {
                if (!Objects.equals(tr.getTenantId(), usuario.getTenantId())) {
                    throw new AccessDeniedException("Acceso STOMP denegado: Trámite de otro tenant.");
                }
                if (usuario.getRol() == RolUsuario.CLIENTE && !Objects.equals(tr.getClienteId(), usuario.getClienteId())) {
                    throw new AccessDeniedException("Acceso STOMP denegado al borrador de otro cliente.");
                }
                return;
            }
        }
        if (colaborativoRepo != null) {
            DocumentoColaborativo dc = colaborativoRepo.findById(docId).orElse(null);
            if (dc != null && dc.getTenantId() != null && !Objects.equals(dc.getTenantId(), usuario.getTenantId())) {
                throw new AccessDeniedException("Acceso STOMP denegado: Nota colaborativa de otro tenant.");
            }
        }
    }
}
