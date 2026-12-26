package com.bpm.inteligente.domain;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "bi_workspace_configs")
public class BiWorkspaceConfig {

    @Id
    private String id;

    @Indexed(unique = true)
    private String tenantId;

    private String embedUrl;

    private String reportName;

    private String workspaceName;

    @Builder.Default
    private int autoRefreshMinutes = 15;

    private String actualizadoPor;

    @Builder.Default
    private Instant actualizadoEn = Instant.now();
}
