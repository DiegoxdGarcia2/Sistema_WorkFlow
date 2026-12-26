package com.bpm.inteligente.controller;

import com.bpm.inteligente.config.DatabaseSeeder;
import com.bpm.inteligente.service.MegaDatabaseSeeder;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@Profile("!prod")
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    private final MongoTemplate mongoTemplate;
    private final DatabaseSeeder seeder;
    private final MegaDatabaseSeeder megaSeeder;

    @DeleteMapping("/reset-database")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetDatabase(
            @RequestHeader(value = "X-Confirm-Dangerous-Op", required = false) String confirm) throws Exception {
        if (!"RESET_ALL_COLLECTIONS".equals(confirm)) {
            throw new AccessDeniedException("Se requiere cabecera de confirmación X-Confirm-Dangerous-Op=RESET_ALL_COLLECTIONS.");
        }
        for (String name : mongoTemplate.getCollectionNames()) {
            mongoTemplate.dropCollection(name);
        }
        seeder.run();
    }

    @PostMapping("/mega-seed")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    @ResponseStatus(HttpStatus.OK)
    public void megaSeed() throws Exception {
        megaSeeder.runMegaSeeder();
    }
}
