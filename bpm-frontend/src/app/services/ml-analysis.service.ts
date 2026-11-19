import { Injectable, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { PoliticaDTO } from '../models/bpm.models';
import { Observable } from 'rxjs';

export interface AnalysisResult {
  findings: Finding[];
  simulation: SimulationResult;
}

export interface Finding {
  type: string;
  severity: 'CRITICAL' | 'WARNING' | 'INFO';
  nodeId: string;
  message: string;
  suggestion: string;
}

export interface SimulationResult {
  averageTotalTimeMinutes: number;
  simulatedInstances: number;
  bottleneckCounts: Record<string, number>;
  averageNodeTimeMinutes: Record<string, number>;
  blockedInstances: number;
}

// ── Fase 3: Insights ──────────────────────────────────
export interface InsightMetrica {
  totalRegistros: number;
  duracionPromedioMinutos: number;
  desviacionEstandar: number;
  tasaCompletitud: number;
}

export interface InsightBottleneck {
  actividadId: string;
  actividadNombre: string;
  promedioMinutos: number;
  desviacionSobre: number;
  severity: 'CRITICAL' | 'WARNING';
  numEjecuciones: number;
}

export interface InsightPrediccion {
  duracionEstimadaDias: number;
  confianza: number;
  factoresRelevantes: string[];
}

export interface InsightsResult {
  politicaId: string | null;
  generadoEn: string;
  metricas: InsightMetrica;
  cuellosBottella: InsightBottleneck[];
  prediccion: InsightPrediccion;
  insightsNaturales: string;
  alertas: { nivel: string; mensaje: string }[];
}

import { environment } from '../../environments/environment';

@Injectable({
  providedIn: 'root'
})
export class MlAnalysisService {
  private apiUrl = `${environment.apiUrl}/ml`;

  // State signals for UI binding
  public lastAnalysis = signal<AnalysisResult | null>(null);
  public isAnalyzing = signal<boolean>(false);

  // Signals for Phase 4 Analytics
  public lastInsights = signal<InsightsResult | null>(null);
  public isLoadingInsights = signal<boolean>(false);

  constructor(private http: HttpClient) {}

  analyze(politica: PoliticaDTO): Observable<AnalysisResult> {
    return this.http.post<AnalysisResult>(`${this.apiUrl}/analyze`, politica);
  }

  simulate(politica: PoliticaDTO, instances: number = 1000): Observable<SimulationResult> {
    return this.http.post<SimulationResult>(`${this.apiUrl}/simulate`, { politica, instances });
  }

  simulateWhatIf(politicaPropuesta: PoliticaDTO, politicaBaselineId?: string, instances: number = 500): Observable<any> {
    return this.http.post<any>(`${this.apiUrl}/what-if`, { politicaPropuesta, politicaBaselineId, instances });
  }

  getHeatmap(politicaId: string): Observable<any> {
    return this.http.get<any>(`${this.apiUrl}/heatmap/${politicaId}`);
  }

  generateWorkflowFromPdf(formData: FormData): Observable<any> {
    return this.http.post<any>(`${environment.aiServiceUrl}/workflow/from-pdf`, formData);
  }

  getInsights(politicaId?: string): Observable<InsightsResult> {
    const params = politicaId ? `?politicaId=${politicaId}` : '';
    return this.http.get<InsightsResult>(`${this.apiUrl}/insights${params}`);
  }

  nlToAggregation(query: string, tenantId?: string, politicaId?: string, history?: any[]): Observable<any> {
    const payload = { query, tenantId, politicaId, history };
    return this.http.post<any>(`${environment.aiServiceUrl}/nl-to-aggregation`, payload);
  }

  exportReport(payload: {
    query?: string;
    collection?: string;
    pipeline?: any[];
    tenantId?: string;
    politicaId?: string;
    format: string;
  }): Observable<Blob> {
    return this.http.post(`${environment.aiServiceUrl}/export-report`, payload, {
      responseType: 'blob'
    });
  }

  checkAiHealth(): Observable<any> {
    // In production, we use a dedicated nginx proxy path to the AI microservice root.
    // In local dev, we call the Python service directly.
    if (environment.production) {
      return this.http.get<any>('/ai-health/');
    }
    const url = environment.aiServiceUrl.replace('/api/ai', '');
    return this.http.get<any>(`${url}/`);
  }
}

