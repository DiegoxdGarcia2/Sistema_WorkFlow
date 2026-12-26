package com.bpm.inteligente.domain;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "sync_dead_letters")
public class SyncDeadLetter {

    @Id
    private String id;

    @Indexed
    private String offlineId;

    @Indexed
    private String tenantId;

    private String usuarioId;
    private Map<String, Object> payload;
    private String errorMessage;
    private int retryCount;

    @Builder.Default
    private Instant failedAt = Instant.now();
}
