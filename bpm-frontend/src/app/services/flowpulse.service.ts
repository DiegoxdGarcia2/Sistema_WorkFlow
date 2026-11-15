import { Injectable, inject, signal } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { environment } from '../../environments/environment';
import { catchError, EMPTY, tap } from 'rxjs';

export interface KpiMetrics {
  hasData: boolean;
  tatHoras: number;
  tatDelta: number | null;
  tatMeta: number;
  medianaHoras: number;
  p90Horas: number;
  tasaCumplimientoSla: number;
  slaDelta: number | null;
  dentroSla: number;
  fueraSla: number;
  slaEvaluados: number;
  slaObjetivo: number;
  volumenTotal: number;
  volumenCerrados: number;
  volumenEnCurso: number;
  volumenPausa: number;
  presupuestoTotalDepartamentos: number;
  costoSalarialHoraPromedio: number;
  costoOperativoTotalBs: number;
  costoPromedioTramiteBs: number;
  indiceCuelloBotella: number;
  casosVarados: number;
  maxVaradoHoras: number;
  deptoCritico: string;
}

export interface DepartmentCycleTime {
  id: string;
  nombre: string;
  slaPorcentaje: number;
  slaEstado: string;
  slaNivel: 'OPTIMAL' | 'NORMAL' | 'CRITICAL' | string;
  tiempoTotal: number;
  metaSla: number;
  tiempoToque: number;
  tiempoEspera: number;
  porcentajeBarra: number;
  casosActivos: number;
  ejecucionesTotal: number;
  ejecucionesHecho: number;
  presupuesto: number;
}

export interface DilacionFactor {
  titulo: string;
  impactoHoras: number;
  depto: string;
  ejecuciones: number;
  activos: number;
  descripcion: string;
}

export interface DiagnosticoEspera {
  porcentajeEspera: number;
  porcentajeToque: number;
  horasEsperaProm: number;
  horasToqueProm: number;
  factoresDilacion: DilacionFactor[];
}

export interface EvolucionSemanas {
  semanas: string[];
  tatHoras: number[];
  tramitesCompletados: number[];
  variacionPorcentaje: number | null;
  nota: string;
}

export interface BottleneckAlert {
  id: string;
  codigo: string;
  codigoRaw: string;
  politicaId: string;
  titulo: string;
  varadoHoras: number;
  depto: string;
  accion: string;
  icono: string;
  severidad: 'CRITICAL' | 'WARNING' | 'INFO' | string;
}

export interface TramiteBreakdownItem {
  id: string;
  politicaId: string;
  proyectoId: string;
  proyectoNombre: string;
  nombre: string;
  codigo: string;
  icono: string;
  iconoColor: string;
  depto: string;
  volumen: number;
  completados: number;
  activos: number;
  tiempoPromedio: string;
  tiempoPromedioVal: number;
  tiempoEspera: string;
  cumplimientoSla: string;
  cumplimientoSlaVal: number;
  costoOperativoBs: number;
  estado: string;
  estadoClase: string;
  dotColor: string;
}

export interface PoliticaFilterOption {
  id: string;
  nombre: string;
  proyectoId: string;
  proyectoNombre: string;
  estaActiva: boolean;
  volumen: number;
}

export interface FlowPulseMetrics {
  kpis: KpiMetrics;
  departamentos: DepartmentCycleTime[];
  diagnosticoEspera: DiagnosticoEspera;
  evolucionSemanas: EvolucionSemanas;
  alertas: BottleneckAlert[];
  tramitesDesglose: TramiteBreakdownItem[];
  politicasDisponibles?: PoliticaFilterOption[];
}

export interface FlowPulseQueryFilters {
  politicaId?: string;
  slaHorasMeta?: number;
  cluster?: string;
}

@Injectable({
  providedIn: 'root'
})
export class FlowPulseService {
  private http = inject(HttpClient);
  private apiUrl = `${environment.apiUrl}/ml/flowpulse-metrics`;

  data = signal<FlowPulseMetrics | null>(null);
  loading = signal<boolean>(false);
  error = signal<string | null>(null);
  activeMetricView = signal<'total' | 'wait'>('total');

  /** Loads real MongoDB-backed FlowPulse executive metrics for the active tenant and filters. */
  loadMetrics(filters: FlowPulseQueryFilters = {}): void {
    this.loading.set(true);
    this.error.set(null);

    let params = new HttpParams();
    if (filters.politicaId && filters.politicaId !== 'all') {
      params = params.set('politicaId', filters.politicaId);
    }
    if (filters.slaHorasMeta && filters.slaHorasMeta > 0) {
      params = params.set('slaHorasMeta', String(filters.slaHorasMeta));
    }
    if (filters.cluster && filters.cluster !== 'all') {
      params = params.set('cluster', filters.cluster);
    }

    this.http.get<FlowPulseMetrics>(this.apiUrl, { params }).pipe(
      catchError(err => {
        const msg = err?.error?.message || err?.message || 'Error conectando con el motor analítico.';
        this.error.set(msg);
        this.loading.set(false);
        return EMPTY;
      }),
      tap(res => {
        this.data.set(res);
        this.loading.set(false);
      })
    ).subscribe();
  }

  toggleMetricView(view: 'total' | 'wait'): void {
    this.activeMetricView.set(view);
  }
}
