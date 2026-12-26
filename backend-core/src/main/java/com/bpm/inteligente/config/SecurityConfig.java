package com.bpm.inteligente.config;

import com.bpm.inteligente.security.BiApiKeyAuthenticationFilter;
import com.bpm.inteligente.security.RateLimitingFilter;
import jakarta.servlet.DispatcherType;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Configuración de seguridad Enterprise (ISO/IEC 25010):
 *   - STATELESS JWT + Rate Limiting + Headers de seguridad
 *   - RBAC estricto (@PreAuthorize) + aislamiento Multi-Tenant
 *   - CORS unificado por patrones (sin @CrossOrigin(origins="*"))
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthFilter;
    private final BiApiKeyAuthenticationFilter biApiKeyAuthFilter;
    private final RateLimitingFilter rateLimitingFilter;
    private final AuthenticationProvider authenticationProvider;

    @Value("${CORS_ALLOWED_ORIGIN:}")
    private String corsAllowedOrigin;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .headers(headers -> headers
                .contentTypeOptions(ct -> {})
                .frameOptions(fo -> fo.sameOrigin())
                .referrerPolicy(rp -> rp.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                .httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(31536000))
            )
            .authorizeHttpRequests(auth -> auth
                .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                .requestMatchers("/api/auth/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/tenants").permitAll()
                .requestMatchers("/api/subscriptions/webhook", "/api/subscriptions/plans").permitAll()
                .requestMatchers("/api/tramites/verify-document/**").permitAll()
                .requestMatchers("/api/tramites/tracking/**", "/api/tramites/*/tracking").permitAll()
                // /download/** y /preview/** validan JWT o dl_token firmado dentro del controlador
                .requestMatchers("/api/archivos/download/**", "/api/archivos/preview/**").permitAll()
                .requestMatchers("/api/onlyoffice/download/**", "/api/onlyoffice/callback").permitAll()
                .requestMatchers("/swagger-ui/**", "/v3/api-docs/**", "/swagger-ui.html").permitAll()
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                .requestMatchers("/actuator/**").hasRole("ADMINISTRADOR")
                .requestMatchers("/ws-bpm/**", "/ws-bpm-sockjs/**").permitAll()
                .anyRequest().authenticated()
            )
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authenticationProvider(authenticationProvider)
            .addFilterBefore(biApiKeyAuthFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(jwtAuthFilter, BiApiKeyAuthenticationFilter.class)
            .addFilterBefore(rateLimitingFilter, JwtAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        List<String> originPatterns = new ArrayList<>(Arrays.asList(
                "http://localhost:4200",
                "http://localhost:50000",
                "http://127.0.0.1:4200",
                "https://*.run.app"
        ));
        if (corsAllowedOrigin != null && !corsAllowedOrigin.isBlank()) {
            for (String origin : corsAllowedOrigin.split(",")) {
                String trimmed = origin.trim();
                if (!trimmed.isEmpty() && !"*".equals(trimmed)) {
                    originPatterns.add(trimmed);
                }
            }
        }
        configuration.setAllowedOriginPatterns(originPatterns);
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(Arrays.asList(
                "Authorization", "Content-Type", "X-Tenant-Id", "X-User-Id",
                "X-BI-Api-Key", "X-Confirm-Dangerous-Op", "X-Confirm-Policy-Delete",
                "Upgrade", "Connection"));
        configuration.setExposedHeaders(Arrays.asList(
                "Authorization", "X-Total-Count", "X-Total-Pages", "X-Page", "X-Page-Size", "Content-Disposition"));
        configuration.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
