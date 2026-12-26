package com.bpm.inteligente.controller;

import com.bpm.inteligente.config.TenantContext;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * API Gateway seguro hacia el microservicio FastAPI (/api/ai-proxy/**).
 * Autentica con JWT en Spring Boot, inyecta TenantContext del usuario autenticado
 * y agrega el secreto inter-servicio X-API-Secret en el servidor (nunca expuesto al navegador).
 */
@Slf4j
@RestController
@RequestMapping("/api/ai-proxy")
public class AiGatewayController {

    private final RestTemplate aiRestTemplate;
    private final ObjectMapper objectMapper;

    @Value("${ai.microservice.url:http://localhost:8000}")
    private String aiMicroserviceUrl;

    @Value("${ai.microservice.secret:dev_secret_local_only}")
    private String aiApiSecret;

    public AiGatewayController(
            @Qualifier("aiRestTemplate") RestTemplate aiRestTemplate,
            ObjectMapper objectMapper) {
        this.aiRestTemplate = aiRestTemplate;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/health")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<byte[]> health() {
        return forwardGet("/", null);
    }

    @GetMapping("/tts")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<byte[]> tts(HttpServletRequest request) {
        return forwardGet("/api/ai/tts", request.getQueryString());
    }

    @PostMapping("/train")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<byte[]> train(@RequestBody(required = false) Map<String, Object> body) {
        return forwardJson(HttpMethod.POST, "/api/ai/train", body != null ? body : new LinkedHashMap<>());
    }

    @RequestMapping(value = "/**", method = {RequestMethod.GET, RequestMethod.POST})
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<byte[]> proxy(HttpServletRequest request) {

        String subPath = extractSubPath(request);
        if (subPath.startsWith("/nl-to-aggregation") || subPath.startsWith("/export-report")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"message\":\"Use /api/bi/v1/nlp/* para analítica BI autorizada.\"}".getBytes(StandardCharsets.UTF_8));
        }

        if (!isAllowedSubPath(subPath)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"message\":\"Ruta de gateway IA no habilitada.\"}".getBytes(StandardCharsets.UTF_8));
        }

        String targetPath = "/api/ai" + subPath;
        if ("GET".equalsIgnoreCase(request.getMethod())) {
            return forwardGet(targetPath, request.getQueryString());
        }

        if (request instanceof MultipartHttpServletRequest multipartReq) {
            return forwardMultipart(targetPath, multipartReq);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        try {
            byte[] rawBody = request.getInputStream().readAllBytes();
            if (rawBody != null && rawBody.length > 0) {
                Map<String, Object> parsed = objectMapper.readValue(rawBody, new TypeReference<>() {});
                if (parsed != null) {
                    payload.putAll(parsed);
                }
            }
        } catch (Exception e) {
            return ResponseEntity.badRequest()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"message\":\"JSON inválido en cuerpo de petición IA.\"}".getBytes(StandardCharsets.UTF_8));
        }

        String tenantId = TenantContext.getCurrentTenant();
        if (tenantId != null && !tenantId.isBlank()) {
            payload.put("tenantId", tenantId);
            payload.put("tenant_id", tenantId);
        }
        return forwardJson(HttpMethod.POST, targetPath, payload);
    }

    private boolean isAllowedSubPath(String subPath) {
        return subPath.startsWith("/vision/")
                || subPath.equals("/stt")
                || subPath.equals("/tts")
                || subPath.equals("/forms/voice-fill")
                || subPath.equals("/mobile/voice-router")
                || subPath.equals("/workflow/from-pdf")
                || subPath.equals("/predict-route")
                || subPath.startsWith("/rag/");
    }

    private String extractSubPath(HttpServletRequest request) {
        String full = (String) request.getAttribute(HandlerMapping.PATH_WITHIN_HANDLER_MAPPING_ATTRIBUTE);
        if (full == null) full = request.getRequestURI();
        int idx = full.indexOf("/api/ai-proxy");
        String sub = idx >= 0 ? full.substring(idx + "/api/ai-proxy".length()) : full;
        if (!sub.startsWith("/")) sub = "/" + sub;
        return sub;
    }

    private ResponseEntity<byte[]> forwardGet(String path, String queryString) {
        String baseUrl = stripSlash(aiMicroserviceUrl) + path;
        UriComponentsBuilder uriBuilder = UriComponentsBuilder.fromHttpUrl(
                baseUrl + (queryString != null && !queryString.isBlank() ? "?" + queryString : ""));
        uriBuilder.replaceQueryParam("tenantId");
        uriBuilder.replaceQueryParam("tenant_id");
        String tenantId = TenantContext.getCurrentTenant();
        if (tenantId != null && !tenantId.isBlank() && !"/".equals(path)) {
            uriBuilder.queryParam("tenantId", tenantId);
        }
        String url = uriBuilder.build(false).toUriString();
        HttpHeaders headers = baseSecretHeaders();
        try {
            ResponseEntity<byte[]> resp = aiRestTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), byte[].class);
            return relayResponse(resp);
        } catch (HttpStatusCodeException ex) {
            return ResponseEntity.status(ex.getStatusCode())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(ex.getResponseBodyAsByteArray());
        } catch (Exception e) {
            log.warn("Error en AI Gateway GET {}: {}", path, e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(("{\"message\":\"Microservicio IA no disponible: " + safeMsg(e.getMessage()) + "\"}").getBytes(StandardCharsets.UTF_8));
        }
    }

    private ResponseEntity<byte[]> forwardJson(HttpMethod method, String path, Map<String, Object> body) {
        String url = stripSlash(aiMicroserviceUrl) + path;
        HttpHeaders headers = baseSecretHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        try {
            ResponseEntity<byte[]> resp = aiRestTemplate.exchange(url, method, new HttpEntity<>(body, headers), byte[].class);
            return relayResponse(resp);
        } catch (HttpStatusCodeException ex) {
            return ResponseEntity.status(ex.getStatusCode())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(ex.getResponseBodyAsByteArray());
        } catch (Exception e) {
            log.warn("Error en AI Gateway POST {}: {}", path, e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(("{\"message\":\"Microservicio IA no disponible: " + safeMsg(e.getMessage()) + "\"}").getBytes(StandardCharsets.UTF_8));
        }
    }

    private ResponseEntity<byte[]> forwardMultipart(String path, MultipartHttpServletRequest multipartReq) {
        String url = stripSlash(aiMicroserviceUrl) + path;
        HttpHeaders headers = baseSecretHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);

        MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        try {
            for (Map.Entry<String, MultipartFile> entry : multipartReq.getFileMap().entrySet()) {
                MultipartFile mf = entry.getValue();
                if (mf != null && !mf.isEmpty()) {
                    final String fname = mf.getOriginalFilename() != null ? mf.getOriginalFilename() : "upload.bin";
                    ByteArrayResource res = new ByteArrayResource(mf.getBytes()) {
                        @Override
                        public String getFilename() {
                            return fname;
                        }
                    };
                    HttpHeaders partHeaders = new HttpHeaders();
                    if (mf.getContentType() != null) {
                        partHeaders.setContentType(MediaType.parseMediaType(mf.getContentType()));
                    }
                    parts.add(entry.getKey(), new HttpEntity<>(res, partHeaders));
                }
            }
            multipartReq.getParameterMap().forEach((k, vals) -> {
                if ("tenantId".equals(k) || "tenant_id".equals(k)) return;
                if (vals != null) {
                    for (String v : vals) parts.add(k, v);
                }
            });
            String tenantId = TenantContext.getCurrentTenant();
            if (tenantId != null && !tenantId.isBlank()) {
                parts.add("tenant_id", tenantId);
                parts.add("tenantId", tenantId);
            }

            ResponseEntity<byte[]> resp = aiRestTemplate.exchange(url, HttpMethod.POST, new HttpEntity<>(parts, headers), byte[].class);
            return relayResponse(resp);
        } catch (HttpStatusCodeException ex) {
            return ResponseEntity.status(ex.getStatusCode())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(ex.getResponseBodyAsByteArray());
        } catch (Exception e) {
            log.warn("Error en AI Gateway multipart {}: {}", path, e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(("{\"message\":\"Error comunicando con microservicio IA: " + safeMsg(e.getMessage()) + "\"}").getBytes(StandardCharsets.UTF_8));
        }
    }

    private ResponseEntity<byte[]> relayResponse(ResponseEntity<byte[]> resp) {
        HttpHeaders outHeaders = new HttpHeaders();
        if (resp.getHeaders().getContentType() != null) {
            outHeaders.setContentType(resp.getHeaders().getContentType());
        }
        if (resp.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION) != null) {
            outHeaders.set(HttpHeaders.CONTENT_DISPOSITION, resp.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION));
        }
        return new ResponseEntity<>(resp.getBody(), outHeaders, resp.getStatusCode());
    }

    private HttpHeaders baseSecretHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-API-Secret", aiApiSecret != null ? aiApiSecret : "dev_secret_local_only");
        return headers;
    }

    private String stripSlash(String s) {
        if (s == null) return "";
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private String safeMsg(String m) {
        return m == null ? "" : m.replace("\"", "'");
    }
}
