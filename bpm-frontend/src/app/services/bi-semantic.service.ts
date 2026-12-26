import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../environments/environment';

export interface BiSchemaTable {
  name: string;
  kind: 'FACT' | 'DIMENSION' | string;
  description: string;
  columns: string[];
}

export interface BiSchemaCatalog {
  version: string;
  model: string;
  tables: BiSchemaTable[];
}

export interface BiApiKeyMeta {
  id: string;
  nombre: string;
  keyPrefix: string;
  scopes: string[];
  activo: boolean;
  creadoPor?: string;
  creadoEn?: string;
  expiraEn?: string;
  ultimoUsoEn?: string;
  plaintextKey?: string;
}

export interface BiWorkspaceConfig {
  id?: string;
  tenantId: string;
  embedUrl: string;
  reportName: string;
  workspaceName: string;
  autoRefreshMinutes: number;
  actualizadoPor?: string;
  actualizadoEn?: string;
}

export interface BiKpisSummary {
  tenantId: string;
  totalTramites: number;
  completados: number;
  enProgreso: number;
  cancelados: number;
  backlogActividades: number;
  slaCompliancePct: number;
  slaBreachCount: number;
  avgCycleTimeHours: number;
  avgWaitTimeMinutes: number;
  totalLaborCostBob: number;
  byPolitica: Array<{ nombre: string; total: number }>;
  byDepartamento: Array<{ departamento: string; total: number }>;
  byPrioridad: Record<string, number>;
  throughputDaily: Array<{ fechaKey: string; count: number }>;
}

@Injectable({ providedIn: 'root' })
export class BiSemanticService {
  private readonly http = inject(HttpClient);
  readonly baseUrl = `${environment.apiUrl}/bi/v1`;

  getSchema(): Observable<BiSchemaCatalog> {
    return this.http.get<BiSchemaCatalog>(`${this.baseUrl}/schema`);
  }

  getKpisSummary(filters: { from?: string; to?: string; politicaId?: string; prioridad?: string } = {}): Observable<BiKpisSummary> {
    let params = new HttpParams();
    if (filters.from) params = params.set('from', filters.from);
    if (filters.to) params = params.set('to', filters.to);
    if (filters.politicaId) params = params.set('politicaId', filters.politicaId);
    if (filters.prioridad) params = params.set('prioridad', filters.prioridad);
    return this.http.get<BiKpisSummary>(`${this.baseUrl}/kpis/summary`, { params });
  }

  getFactTramites(filters: { from?: string; to?: string; politicaId?: string; estado?: string; prioridad?: string; size?: number } = {}): Observable<any[]> {
    let params = new HttpParams().set('size', String(filters.size ?? 250));
    if (filters.from) params = params.set('from', filters.from);
    if (filters.to) params = params.set('to', filters.to);
    if (filters.politicaId) params = params.set('politicaId', filters.politicaId);
    if (filters.estado) params = params.set('estado', filters.estado);
    if (filters.prioridad) params = params.set('prioridad', filters.prioridad);
    return this.http.get<any[]>(`${this.baseUrl}/fact/tramites`, { params });
  }

  downloadDatasetCsv(endpointPath: string, query: Record<string, string> = {}): Observable<Blob> {
    let params = new HttpParams().set('format', 'csv').set('size', '5000');
    Object.entries(query).forEach(([k, v]) => {
      if (v) params = params.set(k, v);
    });
    const clean = endpointPath.startsWith('/') ? endpointPath : `/${endpointPath}`;
    return this.http.get(`${this.baseUrl}${clean}`, { params, responseType: 'blob' });
  }

  listApiKeys(): Observable<BiApiKeyMeta[]> {
    return this.http.get<BiApiKeyMeta[]>(`${this.baseUrl}/api-keys`);
  }

  createApiKey(nombre: string, expiresDays = 365): Observable<BiApiKeyMeta> {
    return this.http.post<BiApiKeyMeta>(`${this.baseUrl}/api-keys`, { nombre, expiresDays });
  }

  revokeApiKey(id: string): Observable<void> {
    return this.http.delete<void>(`${this.baseUrl}/api-keys/${id}`);
  }

  getPowerBiConfig(): Observable<BiWorkspaceConfig> {
    return this.http.get<BiWorkspaceConfig>(`${this.baseUrl}/powerbi/config`);
  }

  savePowerBiConfig(payload: {
    embedUrl: string;
    reportName?: string;
    workspaceName?: string;
    autoRefreshMinutes?: number;
  }): Observable<BiWorkspaceConfig> {
    return this.http.put<BiWorkspaceConfig>(`${this.baseUrl}/powerbi/config`, payload);
  }

  downloadStarterKitZip(apiBaseUrl?: string): Observable<Blob> {
    let params = new HttpParams();
    if (apiBaseUrl) params = params.set('apiBaseUrl', apiBaseUrl);
    return this.http.get(`${this.baseUrl}/powerbi/starter-kit`, { params, responseType: 'blob' });
  }
}
