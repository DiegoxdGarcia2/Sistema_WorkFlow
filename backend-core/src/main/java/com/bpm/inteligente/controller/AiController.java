package com.bpm.inteligente.controller;

import com.bpm.inteligente.dto.AiActionDTO;
import com.bpm.inteligente.dto.AiCommandDTO;
import com.bpm.inteligente.service.AiAssistantService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/asistente")
@RequiredArgsConstructor
@PreAuthorize("hasAnyRole('ADMINISTRADOR', 'DISENADOR')")
public class AiController {

    private final AiAssistantService aiAssistantService;

    @PostMapping("/command")
    public ResponseEntity<AiActionDTO> executeCommand(@RequestBody AiCommandDTO command) {
        AiActionDTO result = aiAssistantService.ejecutarComando(command);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/converse")
    public ResponseEntity<AiActionDTO> converse(@RequestBody AiCommandDTO command) {
        AiActionDTO result = aiAssistantService.conversar(command);
        return ResponseEntity.ok(result);
    }
}
