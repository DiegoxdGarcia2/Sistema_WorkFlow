package com.bpm.inteligente.config;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSocketMessageBroker
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    @Autowired(required = false)
    private StompAuthChannelInterceptor stompAuthChannelInterceptor;

    @Value("${CORS_ALLOWED_ORIGIN:}")
    private String corsAllowedOrigin;

    @Value("${redis.host:localhost}")
    private String redisHost;

    @Value("${redis.port:6379}")
    private int redisPort;

    @Value("${redis.password:}")
    private String redisPassword;

    @Override
    public void configureMessageBroker(MessageBrokerRegistry config) {
        // --- BROKER CONFIGURATION ---
        
        // OPCIÓN 1: Simple Broker (En memoria - Solo para 1 instancia)
        config.enableSimpleBroker("/topic");
        
        // OPCIÓN 2: External Broker Relay (Para escalar con Redis/RabbitMQ)
        /*
        config.enableStompBrokerRelay("/topic")
              .setRelayHost(redisHost)
              .setRelayPort(61613) // Puerto estándar STOMP
              .setClientLogin("guest")
              .setClientPasscode(redisPassword);
        */

        // Prefijo para los mensajes que se envían desde el cliente al servidor (@MessageMapping)
        config.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        if (stompAuthChannelInterceptor != null) {
            registration.interceptors(stompAuthChannelInterceptor);
        }
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        List<String> patterns = new ArrayList<>(Arrays.asList(
                "http://localhost:*", "http://127.0.0.1:*", "https://*.run.app"));
        if (corsAllowedOrigin != null && !corsAllowedOrigin.isBlank()) {
            for (String origin : corsAllowedOrigin.split(",")) {
                String trimmed = origin.trim();
                if (!trimmed.isEmpty() && !"*".equals(trimmed)) {
                    patterns.add(trimmed);
                }
            }
        }
        String[] allowed = patterns.toArray(new String[0]);

        registry.addEndpoint("/ws-bpm")
                .setAllowedOriginPatterns(allowed);

        registry.addEndpoint("/ws-bpm-sockjs")
                .setAllowedOriginPatterns(allowed)
                .withSockJS();
    }
}
