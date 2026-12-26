package com.bpm.inteligente.domain;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "bi_api_keys")
public class BiApiKey {

    @Id
    private String id;

    @Indexed
    private String tenantId;

    private String nombre;

    @Indexed(unique = true)
    private String keyHash;

    private String keyPrefix;

    @Builder.Default
    private List<String> scopes = new ArrayList<>(List.of("BI_READ"));

    @Builder.Default
    private boolean activo = true;

    private String creadoPor;

    @Builder.Default
    private Instant creadoEn = Instant.now();

    private Instant expiraEn;

    private Instant ultimoUsoEn;
}
