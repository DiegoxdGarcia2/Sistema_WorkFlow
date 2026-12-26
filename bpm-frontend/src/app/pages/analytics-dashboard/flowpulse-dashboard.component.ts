import { Component, OnInit, inject, signal, computed } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { NgxEchartsDirective } from 'ngx-echarts';
import type { EChartsOption } from 'echarts';
import {
  FlowPulseService,
  TramiteBreakdownItem,
  BottleneckAlert,
  DepartmentCycleTime,
} from '../../services/flowpulse.service';
import { BiKpisSummary, BiSemanticService } from '../../services/bi-semantic.service';

@Component({
  selector: 'app-flowpulse-dashboard',
  standalone: true,
  imports: [CommonModule, FormsModule, NgxEchartsDirective],
  template: `
    <div class="space-y-8 text-slate-100 pb-20">

      <!-- Top Operational Banner & Real Filter Controls -->
      <div class="flex flex-col xl:flex-row xl:items-center justify-between gap-4 py-4 border-b border-slate-800/50">
        <div class="flex flex-col">
          <div class="flex items-center gap-2">
            <span class="px-2.5 py-1 bg-blue-500/10 border border-blue-500/20 rounded-lg font-mono-badge text-[10px] text-blue-400 uppercase tracking-wider font-semibold">
              Mando Operativo
            </span>
            <span class="text-slate-600">•</span>
            <span class="font-mono-badge text-[10px] text-slate-400 uppercase tracking-wider font-medium">
              MongoDB Atlas // Datos Reales en Tiempo Real
            </span>
          </div>
          <div class="flex items-baseline gap-3 mt-2">
            <h1 class="text-2xl md:text-3xl font-extrabold tracking-tight text-slate-100">
              Rendimiento de Procesos & Workflows
            </h1>
            @if (metrics()?.kpis?.hasData) {
              <span class="font-mono-data text-xs text-emerald-400 px-2.5 py-0.5 bg-emerald-500/10 border border-emerald-500/20 rounded-lg">
                {{ metrics()?.kpis?.volumenTotal }} trámites auditados
              </span>
            }
          </div>
        </div>

        <!-- Real Filters & Export Actions -->
        <div class="flex flex-wrap items-center gap-3">
          <!-- Toggle View (Ciclo Total vs Espera) -->
          <div class="flex items-center bg-slate-900/80 border border-slate-800 rounded-2xl p-1">
            <button
              type="button"
              (click)="flowService.toggleMetricView('total')"
              [class]="flowService.activeMetricView() === 'total' ? 'bg-blue-600 text-white shadow-lg shadow-blue-600/30 font-bold' : 'text-slate-400 hover:text-slate-200'"
              class="px-3.5 py-1.5 font-mono-badge text-xs rounded-xl transition-all cursor-pointer">
              Tiempo Ciclo Total
            </button>
            <button
              type="button"
              (click)="flowService.toggleMetricView('wait')"
              [class]="flowService.activeMetricView() === 'wait' ? 'bg-blue-600 text-white shadow-lg shadow-blue-600/30 font-bold' : 'text-slate-400 hover:text-slate-200'"
              class="px-3.5 py-1.5 font-mono-badge text-xs rounded-xl transition-all cursor-pointer">
              Tiempo Neto en Espera
            </button>
          </div>

          <!-- Politica / Proceso Filter -->
          <div class="flex items-center gap-2 bg-slate-900/80 border border-slate-800 px-3 py-2 rounded-2xl text-xs">
            <span class="material-symbols-outlined text-slate-400 text-base">account_tree</span>
            <select
              [(ngModel)]="selectedPoliticaId"
              (ngModelChange)="aplicarFiltros()"
              class="bg-transparent text-slate-200 text-xs focus:outline-none cursor-pointer max-w-[200px]">
              <option value="all" class="bg-slate-900 text-slate-200">Todos los Procesos</option>
              @for (p of metrics()?.politicasDisponibles || []; track p.id) {
                <option [value]="p.id" class="bg-slate-900 text-slate-200">
                  {{ p.nombre }} ({{ p.volumen }})
                </option>
              }
            </select>
          </div>

          <!-- Cluster Filter (Wired to Backend) -->
          <div class="flex items-center gap-2 bg-slate-900/80 border border-slate-800 px-3 py-2 rounded-2xl text-xs">
            <span class="material-symbols-outlined text-slate-400 text-base">filter_alt</span>
            <select
              [(ngModel)]="selectedCluster"
              (ngModelChange)="aplicarFiltros()"
              class="bg-transparent text-slate-200 text-xs focus:outline-none cursor-pointer">
              <option value="all" class="bg-slate-900 text-slate-200">Todos los Estados</option>
              <option value="active" class="bg-slate-900 text-slate-200">Solo Casos Activos</option>
              <option value="sla-breach" class="bg-slate-900 text-slate-200">Con Desviación SLA</option>
            </select>
          </div>

          <!-- Date & Priority Pro Filters -->
          <div class="flex items-center gap-1.5 bg-slate-900/80 border border-slate-800 px-2.5 py-1.5 rounded-2xl text-xs">
            <input type="date" [(ngModel)]="fromDate" (change)="aplicarFiltros()" aria-label="Fecha desde"
                   class="bg-transparent text-slate-200 text-[11px] focus:outline-none" />
            <span class="text-slate-600">→</span>
            <input type="date" [(ngModel)]="toDate" (change)="aplicarFiltros()" aria-label="Fecha hasta"
                   class="bg-transparent text-slate-200 text-[11px] focus:outline-none" />
          </div>

          <div class="flex items-center gap-1.5 bg-slate-900/80 border border-slate-800 px-3 py-2 rounded-2xl text-xs">
            <select [(ngModel)]="selectedPrioridad" (ngModelChange)="aplicarFiltros()" aria-label="Filtrar por prioridad"
                    class="bg-transparent text-slate-200 text-xs focus:outline-none cursor-pointer">
              <option value="all" class="bg-slate-900">Prioridad: Todas</option>
              <option value="NORMAL" class="bg-slate-900">NORMAL</option>
              <option value="ALTA" class="bg-slate-900">ALTA</option>
              <option value="URGENTE" class="bg-slate-900">URGENTE</option>
            </select>
          </div>

          <!-- Configurable SLA Threshold -->
          <div class="flex items-center gap-2 bg-slate-900/80 border border-slate-800 px-3 py-2 rounded-2xl text-xs" title="Umbral SLA configurable para evaluación">
            <span class="font-mono-badge text-[10px] text-slate-400 uppercase">Meta SLA (h):</span>
            <input
              type="number"
              min="1"
              max="720"
              [(ngModel)]="slaHorasMeta"
              (change)="aplicarFiltros()"
              class="w-14 bg-slate-950 border border-slate-700 rounded-lg px-2 py-0.5 text-xs text-slate-100 text-center focus:outline-none focus:border-blue-500" />
          </div>

          <!-- Real Export Actions -->
          <div class="flex items-center gap-1.5">
            <button
              type="button"
              (click)="abrirDrillThrough('Expedientes Filtrados')"
              class="flex items-center gap-1.5 bg-indigo-600/20 hover:bg-indigo-600/35 border border-indigo-500/35 text-indigo-200 px-3 py-2 rounded-2xl transition-all text-xs font-semibold cursor-pointer">
              <span class="material-symbols-outlined text-base">manage_search</span>
              <span>Drill-Through</span>
            </button>
            <button
              type="button"
              (click)="exportarStarSchemaCsv()"
              class="flex items-center gap-1.5 bg-slate-900/80 hover:bg-slate-800 border border-slate-800 text-slate-200 px-3 py-2 rounded-2xl transition-all text-xs font-semibold shadow-lg cursor-pointer">
              <span class="material-symbols-outlined text-base text-amber-400">dataset</span>
              <span>Star Schema CSV</span>
            </button>
            <button
              type="button"
              (click)="exportarCSV()"
              [disabled]="!metrics()?.kpis?.hasData"
              class="flex items-center gap-1.5 bg-slate-900/80 hover:bg-slate-800 disabled:opacity-40 border border-slate-800 text-slate-200 px-3 py-2 rounded-2xl transition-all text-xs font-semibold shadow-lg cursor-pointer">
              <span class="material-symbols-outlined text-base text-emerald-400">table_chart</span>
              <span>CSV</span>
            </button>
            <button
              type="button"
              (click)="exportarJSON()"
              [disabled]="!metrics()?.kpis?.hasData"
              class="flex items-center gap-1.5 bg-slate-900/80 hover:bg-slate-800 disabled:opacity-40 border border-slate-800 text-slate-200 px-3 py-2 rounded-2xl transition-all text-xs font-semibold shadow-lg cursor-pointer">
              <span class="material-symbols-outlined text-base text-blue-400">data_object</span>
              <span>JSON</span>
            </button>
          </div>
        </div>
      </div>

      <!-- Loading Skeleton -->
      @if (flowService.loading()) {
        <div class="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 xl:grid-cols-5 gap-5">
          @for (i of [1,2,3,4,5]; track i) {
            <div class="h-40 bg-slate-900/50 border border-slate-800 rounded-3xl animate-pulse"></div>
          }
        </div>
      }

      <!-- Honest Error State -->
      @if (flowService.error(); as errMsg) {
        <div class="p-8 rounded-3xl border border-rose-500/30 bg-rose-500/5 text-center space-y-3">
          <span class="material-symbols-outlined text-4xl text-rose-400">cloud_off</span>
          <h3 class="text-lg font-bold text-rose-300">No se pudieron cargar las métricas reales</h3>
          <p class="text-xs text-slate-400 max-w-lg mx-auto">{{ errMsg }}</p>
          <button
            type="button"
            (click)="aplicarFiltros()"
            class="px-4 py-2 rounded-xl bg-rose-600 hover:bg-rose-500 text-white text-xs font-bold cursor-pointer">
            Reintentar Consulta
          </button>
        </div>
      }

      <!-- Honest Empty State -->
      @if (!flowService.loading() && !flowService.error() && metrics() && !metrics()?.kpis?.hasData) {
        <div class="p-12 rounded-3xl border border-dashed border-slate-800 bg-slate-900/30 text-center space-y-3">
          <span class="material-symbols-outlined text-4xl text-slate-500">analytics</span>
          <h3 class="text-lg font-bold text-slate-200">Sin registros para los filtros seleccionados</h3>
          <p class="text-xs text-slate-400 max-w-md mx-auto">
            No se encontraron trámites o ejecuciones de actividades en MongoDB Atlas que coincidan con el proceso o clúster actual.
          </p>
          <button
            type="button"
            (click)="resetearFiltros()"
            class="px-4 py-2 rounded-xl bg-blue-600 hover:bg-blue-500 text-white text-xs font-bold cursor-pointer">
            Restablecer Filtros
          </button>
        </div>
      }

      <!-- KPI Metric Cards Row (5 Real Dimensions x Measures) -->
      @if (!flowService.loading() && !flowService.error() && metrics(); as m) {
        @if (m.kpis.hasData) {
          <div class="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 xl:grid-cols-5 gap-5">

            <!-- 1. TAT Card (Real Cycle Time) -->
            <div class="bg-slate-900/60 backdrop-blur-xl border border-slate-800 rounded-3xl p-5 flex flex-col justify-between shadow-2xl hover:border-slate-700 transition-all">
              <div class="flex items-center justify-between">
                <span class="font-mono-badge text-[11px] uppercase text-slate-400 tracking-wider">
                  Tiempo Promedio Resolución (TAT)
                </span>
                <span class="material-symbols-outlined text-blue-400 text-xl">timer</span>
              </div>
              <div class="my-3 flex items-baseline gap-2">
                <span class="text-3xl font-black text-slate-100 tracking-tight">{{ m.kpis.tatHoras }}</span>
                <span class="font-mono-data text-xs text-slate-400 font-medium">horas</span>
              </div>
              <div class="flex flex-col gap-2">
                <div class="flex items-center gap-2">
                  @if (m.kpis.tatDelta !== null) {
                    <span
                      [class]="m.kpis.tatDelta <= 0 ? 'text-emerald-400 bg-emerald-500/10 border-emerald-500/20' : 'text-rose-400 bg-rose-500/10 border-rose-500/20'"
                      class="font-mono-badge text-[11px] px-2 py-0.5 border font-semibold rounded-lg flex items-center gap-1">
                      <span class="material-symbols-outlined text-xs">
                        {{ m.kpis.tatDelta <= 0 ? 'trending_down' : 'trending_up' }}
                      </span>
                      {{ m.kpis.tatDelta > 0 ? '+' : '' }}{{ m.kpis.tatDelta }}% sem.
                    </span>
                  } @else {
                    <span class="font-mono-badge text-[10px] text-slate-400 bg-slate-800/80 px-2 py-0.5 rounded-lg">
                      Ciclo medido real
                    </span>
                  }
                  <span class="text-slate-400 font-mono-badge text-[10px]">Meta SLA {{ m.kpis.tatMeta }}h</span>
                </div>
                <div class="w-full h-1.5 bg-slate-800 rounded-full overflow-hidden">
                  <div
                    [class]="m.kpis.tatHoras <= m.kpis.tatMeta ? 'bg-blue-500' : 'bg-rose-500'"
                    class="h-full transition-all duration-700"
                    [style.width.%]="tatProgressPct(m.kpis.tatHoras, m.kpis.tatMeta)">
                  </div>
                </div>
                <div class="text-slate-400 text-[11px] flex justify-between pt-1">
                  <span>Mediana: <strong class="text-slate-200">{{ m.kpis.medianaHoras }}h</strong></span>
                  <span>P90: <strong class="text-slate-200">{{ m.kpis.p90Horas }}h</strong></span>
                </div>
              </div>
            </div>

            <!-- 2. SLA Compliance Card (Real SLA Evaluation) -->
            <div class="bg-slate-900/60 backdrop-blur-xl border border-slate-800 rounded-3xl p-5 flex flex-col justify-between shadow-2xl hover:border-slate-700 transition-all">
              <div class="flex items-center justify-between">
                <span class="font-mono-badge text-[11px] uppercase text-slate-400 tracking-wider">
                  Cumplimiento SLA ({{ m.kpis.tatMeta }}h)
                </span>
                <span class="material-symbols-outlined text-emerald-400 text-xl">verified</span>
              </div>
              <div class="my-3 flex items-baseline gap-2">
                <span class="text-3xl font-black text-emerald-400 tracking-tight">{{ m.kpis.tasaCumplimientoSla }}%</span>
                <span class="font-mono-data text-xs text-slate-400 font-medium">en plazo</span>
              </div>
              <div class="flex flex-col gap-2">
                <div class="flex items-center gap-2">
                  @if (m.kpis.slaDelta !== null) {
                    <span
                      [class]="m.kpis.slaDelta >= 0 ? 'text-emerald-400 bg-emerald-500/10 border-emerald-500/20' : 'text-rose-400 bg-rose-500/10 border-rose-500/20'"
                      class="font-mono-badge text-[11px] px-2 py-0.5 border font-semibold rounded-lg">
                      {{ m.kpis.slaDelta >= 0 ? '+' : '' }}{{ m.kpis.slaDelta }} pts
                    </span>
                  }
                  <span class="text-slate-400 font-mono-badge text-[10px]">
                    {{ m.kpis.slaEvaluados }} casos evaluados
                  </span>
                </div>
                <div class="w-full h-1.5 bg-slate-800 rounded-full overflow-hidden">
                  <div class="h-full bg-emerald-500 transition-all duration-700" [style.width.%]="m.kpis.tasaCumplimientoSla"></div>
                </div>
                <div class="text-slate-400 text-[11px] flex justify-between pt-1">
                  <span>En SLA: <strong class="text-slate-200">{{ m.kpis.dentroSla }}</strong></span>
                  <span>Fuera: <strong class="text-rose-400">{{ m.kpis.fueraSla }}</strong></span>
                </div>
              </div>
            </div>

            <!-- 3. Throughput / Volume Card (Real Breakdown) -->
            <div class="bg-slate-900/60 backdrop-blur-xl border border-slate-800 rounded-3xl p-5 flex flex-col justify-between shadow-2xl hover:border-slate-700 transition-all">
              <div class="flex items-center justify-between">
                <span class="font-mono-badge text-[11px] uppercase text-slate-400 tracking-wider">
                  Volumen de Trámites
                </span>
                <span class="material-symbols-outlined text-sky-400 text-xl">bar_chart</span>
              </div>
              <div class="my-3 flex items-baseline gap-2">
                <span class="text-3xl font-black text-slate-100 tracking-tight">{{ m.kpis.volumenTotal }}</span>
                <span class="font-mono-data text-xs text-slate-400 font-medium">instancias</span>
              </div>
              <div class="flex flex-col gap-2">
                <div class="text-slate-300 font-mono-badge text-[11px] font-medium flex justify-between">
                  <span>Cerrados: {{ pctVolume(m.kpis.volumenCerrados, m.kpis.volumenTotal) }}%</span>
                  <span>Activos: {{ pctVolume(m.kpis.volumenEnCurso, m.kpis.volumenTotal) }}%</span>
                </div>
                <div class="w-full h-1.5 bg-slate-800 rounded-full overflow-hidden flex">
                  <div class="h-full bg-emerald-500" [style.width.%]="pctVolume(m.kpis.volumenCerrados, m.kpis.volumenTotal)"></div>
                  <div class="h-full bg-blue-500" [style.width.%]="pctVolume(m.kpis.volumenEnCurso, m.kpis.volumenTotal)"></div>
                  <div class="h-full bg-rose-500" [style.width.%]="pctVolume(m.kpis.volumenPausa, m.kpis.volumenTotal)"></div>
                </div>
                <div class="text-slate-400 text-[11px] flex justify-between pt-1">
                  <span>Fin: <strong class="text-slate-200">{{ m.kpis.volumenCerrados }}</strong></span>
                  <span>Curso: <strong class="text-blue-400">{{ m.kpis.volumenEnCurso }}</strong></span>
                  <span>Canc: <strong class="text-rose-400">{{ m.kpis.volumenPausa }}</strong></span>
                </div>
              </div>
            </div>

            <!-- 4. Real Financial Card (Cargos + Departamentos Presupuesto) -->
            <div class="bg-slate-900/60 backdrop-blur-xl border border-slate-800 rounded-3xl p-5 flex flex-col justify-between shadow-2xl hover:border-slate-700 transition-all">
              <div class="flex items-center justify-between">
                <span class="font-mono-badge text-[11px] uppercase text-slate-400 tracking-wider">
                  Costo Operativo Real (Bs)
                </span>
                <span class="material-symbols-outlined text-amber-400 text-xl">payments</span>
              </div>
              <div class="my-3 flex items-baseline gap-2">
                <span class="text-3xl font-black text-amber-400 tracking-tight">Bs {{ m.kpis.costoOperativoTotalBs | number:'1.0-0' }}</span>
                <span class="font-mono-badge text-[11px] text-slate-400">ejecución</span>
              </div>
              <div class="flex flex-col gap-2">
                <div class="flex items-center justify-between text-[11px] text-slate-300 font-mono-badge">
                  <span>Tarifa prom: Bs {{ m.kpis.costoSalarialHoraPromedio }}/h</span>
                  <span class="text-slate-400">160h/mes</span>
                </div>
                <div class="w-full h-1.5 bg-slate-800 rounded-full overflow-hidden">
                  <div
                    class="h-full bg-amber-500 transition-all duration-700"
                    [style.width.%]="m.kpis.presupuestoTotalDepartamentos > 0 ? minPct((m.kpis.costoOperativoTotalBs / m.kpis.presupuestoTotalDepartamentos) * 100) : 0">
                  </div>
                </div>
                <div class="text-slate-400 text-[11px] flex justify-between pt-1">
                  <span>Prom/trám: <strong class="text-slate-200">Bs {{ m.kpis.costoPromedioTramiteBs }}</strong></span>
                  <span>Presup: <strong class="text-emerald-400">Bs {{ (m.kpis.presupuestoTotalDepartamentos / 1000) | number:'1.0-0' }}k</strong></span>
                </div>
              </div>
            </div>

            <!-- 5. Bottleneck / Active Aging Card -->
            <div class="bg-slate-900/60 backdrop-blur-xl border border-slate-800 rounded-3xl p-5 flex flex-col justify-between shadow-2xl hover:border-slate-700 transition-all">
              <div class="flex items-center justify-between">
                <span class="font-mono-badge text-[11px] uppercase text-slate-400 tracking-wider">
                  Índice Cuello de Botella
                </span>
                <span class="material-symbols-outlined text-rose-400 text-xl">warning</span>
              </div>
              <div class="my-3 flex items-baseline gap-2">
                <span class="text-3xl font-black text-rose-400 tracking-tight">{{ m.kpis.indiceCuelloBotella }}%</span>
                <span class="font-mono-badge text-[11px] text-slate-400 font-medium">activos > SLA</span>
              </div>
              <div class="flex flex-col gap-2">
                <div class="flex items-center justify-between font-mono-badge text-[11px] text-rose-400 font-medium">
                  <span class="flex items-center gap-1.5">
                    <span class="w-2 h-2 rounded-full bg-rose-500 animate-pulse"></span>
                    {{ m.kpis.casosVarados }} casos > {{ m.kpis.tatMeta }}h
                  </span>
                  <span class="text-slate-400">Máx: {{ m.kpis.maxVaradoHoras }}h</span>
                </div>
                <div class="w-full h-1.5 bg-slate-800 rounded-full overflow-hidden">
                  <div class="h-full bg-rose-500 transition-all duration-700" [style.width.%]="m.kpis.indiceCuelloBotella"></div>
                </div>
                <div class="text-slate-400 text-[11px] flex justify-between pt-1">
                  <span class="truncate">Dpto más lento: <strong class="text-slate-200">{{ m.kpis.deptoCritico }}</strong></span>
                </div>
              </div>
            </div>

          </div>

          <!-- Primary Analytics Canvas Grid (Bento Arrangement) -->
          <div class="grid grid-cols-1 xl:grid-cols-12 gap-8">

            <!-- Left Column (8 cols): Department Dimension & Real Weekly Evolution -->
            <div class="xl:col-span-8 flex flex-col gap-8">

              <!-- Section A: Dimensión Departamento × Tiempos Reales y Carga -->
              <div class="bg-slate-900/60 backdrop-blur-xl border border-slate-800 rounded-3xl p-6 md:p-8 shadow-2xl flex flex-col">
                <div class="flex flex-col md:flex-row md:items-center justify-between gap-3 pb-4 border-b border-slate-800/60">
                  <div class="flex flex-col">
                    <div class="flex items-center gap-2.5">
                      <span class="w-2.5 h-2.5 rounded-full bg-blue-500"></span>
                      <h2 class="text-lg text-slate-100 font-bold">
                        Dimensión: Departamento × Tiempo de Ciclo y Carga
                      </h2>
                    </div>
                    <p class="text-slate-400 text-xs mt-1">
                      Tiempos promedio reales de ejecución (toque), espera entre etapas, cola activa y presupuesto asignado.
                    </p>
                  </div>
                  <div class="flex items-center gap-4 self-start md:self-auto font-mono-badge text-xs text-slate-400">
                    <span class="flex items-center gap-1.5">
                      <span class="w-2.5 h-2.5 rounded-full bg-blue-500"></span>
                      {{ flowService.activeMetricView() === 'total' ? 'Tiempo Total' : 'Tiempo Espera' }}
                    </span>
                    <span class="flex items-center gap-1.5">
                      <span class="w-2.5 h-2.5 rounded-full bg-slate-500"></span>
                      Meta {{ m.kpis.tatMeta }}h
                    </span>
                  </div>
                </div>

                <div class="flex flex-col gap-3.5 mt-5">
                  @for (d of m.departamentos; track d.id) {
                    <div class="flex flex-col gap-2 p-4 bg-slate-950/50 border border-slate-800/60 rounded-2xl transition-all hover:border-slate-700">
                      <div class="flex flex-wrap items-center justify-between gap-2 text-xs">
                        <div class="flex items-center gap-2.5">
                          <span class="font-bold text-slate-100">{{ d.nombre }}</span>
                          <span
                            [class]="d.slaNivel === 'CRITICAL' ? 'bg-rose-500/10 text-rose-400 border-rose-500/20' : (d.slaNivel === 'OPTIMAL' ? 'bg-emerald-500/10 text-emerald-400 border-emerald-500/20' : 'bg-blue-500/10 text-blue-400 border-blue-500/20')"
                            class="font-mono-badge text-[10px] px-2 py-0.5 border font-semibold rounded-lg">
                            {{ d.slaEstado }}
                          </span>
                        </div>
                        <div class="font-mono-data text-xs text-slate-200">
                          <strong [class.text-rose-400]="d.slaNivel === 'CRITICAL'" [class.text-blue-400]="d.slaNivel !== 'CRITICAL'" class="font-bold">
                            {{ flowService.activeMetricView() === 'total' ? d.tiempoTotal : d.tiempoEspera }}h
                          </strong>
                          <span class="text-slate-400"> / Meta {{ d.metaSla }}h</span>
                        </div>
                      </div>

                      <div class="relative w-full h-3 bg-slate-800/80 rounded-full overflow-hidden">
                        <div
                          [class]="d.slaNivel === 'CRITICAL' ? 'bg-rose-500' : (d.slaNivel === 'OPTIMAL' ? 'bg-emerald-500' : 'bg-blue-500')"
                          class="h-full rounded-full transition-all duration-700"
                          [style.width.%]="deptBarWidth(d)">
                        </div>
                      </div>

                      <div class="flex flex-wrap items-center justify-between gap-2 font-mono-badge text-[11px] text-slate-400 pt-1">
                        <span>
                          Toque prom: <strong class="text-slate-200">{{ d.tiempoToque }}h</strong>
                          &bull; Espera prom: <strong class="text-slate-200">{{ d.tiempoEspera }}h</strong>
                        </span>
                        <span>
                          Cola activa: <strong class="text-amber-400">{{ d.casosActivos }}</strong>
                          &bull; Ejecuciones: <strong class="text-slate-200">{{ d.ejecucionesTotal }}</strong>
                          @if (d.presupuesto > 0) {
                            &bull; Presup: <strong class="text-emerald-400">Bs {{ (d.presupuesto / 1000) | number:'1.0-0' }}k</strong>
                          }
                        </span>
                      </div>
                    </div>
                  } @empty {
                    <div class="py-8 text-center text-xs text-slate-500">
                      Sin ejecuciones departamentales registradas para este filtro.
                    </div>
                  }
                </div>
              </div>

              <!-- Section B: Dimensión Tiempo (Semanas ISO Reales) × TAT & Volumen (ECharts) -->
              <div class="bg-slate-900/60 backdrop-blur-xl border border-slate-800 rounded-3xl p-6 md:p-8 shadow-2xl flex flex-col">
                <div class="flex flex-col md:flex-row md:items-center justify-between gap-3 pb-4 border-b border-slate-800/60">
                  <div class="flex flex-col">
                    <div class="flex items-center gap-2.5">
                      <span class="w-2.5 h-2.5 rounded-full bg-indigo-500"></span>
                      <h2 class="text-lg text-slate-100 font-bold">
                        Dimensión: Evolución Semanal (Cohortes ISO Reales)
                      </h2>
                    </div>
                    <p class="text-slate-400 text-xs mt-1">
                      {{ m.evolucionSemanas.nota }}
                    </p>
                  </div>
                </div>

                @if (weeklyChartOptions(); as evoOpt) {
                  <div class="mt-4 w-full h-[270px]">
                    <div echarts [options]="evoOpt" (chartClick)="onWeeklyChartClick($event)" class="w-full h-full cursor-pointer"></div>
                  </div>
                } @else {
                  <div class="py-12 text-center text-xs text-slate-500">
                    Se necesitan trámites completados con fecha de cierre para graficar la serie semanal.
                  </div>
                }
              </div>
            </div>

            <!-- Right Column (4 cols): Real Bottleneck Alerts & Wait/Touch Ratio -->
            <div class="xl:col-span-4 flex flex-col gap-8">

              <!-- Section C: Alertas Tempranas Reales -->
              <div class="bg-slate-900/60 backdrop-blur-xl border border-slate-800 rounded-3xl p-6 md:p-8 shadow-2xl flex flex-col">
                <div class="flex items-center justify-between pb-4 border-b border-slate-800/60">
                  <div class="flex items-center gap-2">
                    <span class="material-symbols-outlined text-amber-400 text-xl">notifications_active</span>
                    <h2 class="text-lg text-slate-100 font-bold">Alertas Tempranas</h2>
                  </div>
                  <span class="font-mono-badge text-[10px] px-2.5 py-0.5 bg-amber-500/10 text-amber-400 border border-amber-500/20 font-semibold rounded-lg">
                    {{ m.alertas.length }} activos
                  </span>
                </div>

                <div class="flex flex-col gap-3.5 mt-5">
                  @for (a of m.alertas; track a.id) {
                    <div class="p-4 bg-slate-950/50 border border-slate-800/60 rounded-2xl flex flex-col gap-2.5 transition-all hover:border-slate-700">
                      <div class="flex items-center justify-between">
                        <span
                          [class]="a.severidad === 'CRITICAL' ? 'bg-rose-500/10 text-rose-400 border-rose-500/20' : (a.severidad === 'WARNING' ? 'bg-amber-500/10 text-amber-400 border-amber-500/20' : 'bg-blue-500/10 text-blue-400 border-blue-500/20')"
                          class="font-mono-data text-[10px] font-bold px-2 py-0.5 border rounded-lg">
                          {{ a.codigo }}
                        </span>
                        <span class="font-mono-data text-xs font-semibold text-rose-400">
                          {{ a.varadoHoras }}h transcurridas
                        </span>
                      </div>
                      <p class="text-xs text-slate-200 font-medium leading-relaxed">
                        {{ a.titulo }}
                      </p>
                      <div class="flex items-center justify-between pt-2 border-t border-slate-800/40">
                        <span class="font-mono-badge text-[11px] text-slate-400">Depto: {{ a.depto }}</span>
                        <div class="flex items-center gap-2">
                          <button
                            type="button"
                            (click)="verTracking(a)"
                            class="text-xs font-bold text-slate-300 hover:text-white cursor-pointer">
                            Seguimiento
                          </button>
                          <button
                            type="button"
                            (click)="gestionarAlerta(a)"
                            class="text-xs font-bold text-blue-400 hover:text-blue-300 flex items-center gap-1 cursor-pointer">
                            <span>Bandeja</span>
                            <span class="material-symbols-outlined text-xs">{{ a.icono }}</span>
                          </button>
                        </div>
                      </div>
                    </div>
                  } @empty {
                    <div class="py-8 text-center text-xs text-emerald-400">
                      Sin trámites activos atascados para los filtros actuales.
                    </div>
                  }
                </div>
              </div>

              <!-- Section D: Diagnóstico Real Espera vs. Ejecución (Toque) -->
              <div class="bg-slate-900/60 backdrop-blur-xl border border-slate-800 rounded-3xl p-6 md:p-8 shadow-2xl flex flex-col">
                <div class="flex items-center justify-between pb-4 border-b border-slate-800/60">
                  <h2 class="text-lg text-slate-100 font-bold">Diagnóstico: Espera vs. Ejecución</h2>
                  <span class="material-symbols-outlined text-slate-400 text-xl">donut_large</span>
                </div>

                <!-- Dynamic SVG Donut bound strictly to real percentages -->
                <div class="flex items-center justify-center my-6 relative">
                  <svg class="w-40 h-40 transform -rotate-90" viewBox="0 0 36 36">
                    <circle cx="18" cy="18" r="15.915" fill="none" stroke="#1e293b" stroke-width="3.5" />
                    <circle
                      cx="18" cy="18" r="15.915" fill="none" stroke="#f59e0b" stroke-width="3.5"
                      [attr.stroke-dasharray]="m.diagnosticoEspera.porcentajeEspera + ', 100'" />
                    <circle
                      cx="18" cy="18" r="15.915" fill="none" stroke="#3b82f6" stroke-width="3.5"
                      [attr.stroke-dasharray]="m.diagnosticoEspera.porcentajeToque + ', 100'"
                      [attr.stroke-dashoffset]="'-' + m.diagnosticoEspera.porcentajeEspera" />
                  </svg>
                  <div class="absolute inset-0 flex flex-col items-center justify-center text-center">
                    <span class="font-mono-badge text-[10px] text-slate-400 uppercase font-medium">Ejecución</span>
                    <span class="text-2xl font-black text-blue-400">{{ m.diagnosticoEspera.porcentajeToque }}%</span>
                    <span class="font-mono-badge text-[10px] text-amber-400">{{ m.diagnosticoEspera.porcentajeEspera }}% Espera</span>
                  </div>
                </div>

                <div class="grid grid-cols-2 gap-3 mb-4 text-xs">
                  <div class="p-3 bg-slate-950/60 border border-slate-800/60 rounded-xl">
                    <span class="text-[10px] font-mono-badge text-amber-400 uppercase">Espera en Cola</span>
                    <div class="text-base font-bold text-slate-100 mt-0.5">{{ m.diagnosticoEspera.horasEsperaProm }}h prom</div>
                  </div>
                  <div class="p-3 bg-slate-950/60 border border-slate-800/60 rounded-xl">
                    <span class="text-[10px] font-mono-badge text-blue-400 uppercase">Tiempo de Toque</span>
                    <div class="text-base font-bold text-slate-100 mt-0.5">{{ m.diagnosticoEspera.horasToqueProm }}h prom</div>
                  </div>
                </div>

                <!-- Real Bottleneck Activities -->
                <div class="flex flex-col gap-3">
                  <span class="font-mono-badge text-[10px] uppercase text-slate-500 tracking-wider">
                    Actividades con Mayor Duración Real
                  </span>
                  @for (f of m.diagnosticoEspera.factoresDilacion; track f.titulo) {
                    <div class="p-3.5 bg-slate-950/50 border border-slate-800/60 rounded-2xl flex flex-col gap-1">
                      <div class="flex justify-between items-center text-xs gap-2">
                        <span class="font-semibold text-slate-100 truncate">{{ f.titulo }}</span>
                        <span class="font-mono-data text-amber-400 font-bold shrink-0">{{ f.impactoHoras }}h prom</span>
                      </div>
                      <p class="text-[11px] text-slate-400 leading-relaxed">{{ f.descripcion }}</p>
                    </div>
                  }
                </div>
              </div>

            </div>

          </div>

          <!-- Section E: Dimensión Tipología de Trámite (Política) × Medidas Reales -->
          <div class="bg-slate-900/60 backdrop-blur-xl border border-slate-800 rounded-3xl shadow-2xl overflow-hidden flex flex-col">
            <div class="p-6 md:p-8 border-b border-slate-800/60 flex flex-col md:flex-row md:items-center justify-between gap-4">
              <div>
                <h2 class="text-lg text-slate-100 font-bold">
                  Desglose Operativo por Tipología de Trámite (Proceso)
                </h2>
                <p class="text-slate-400 text-xs mt-1">
                  Agrupación real de trámites por política de negocio: volumen, tiempos de ciclo/espera, costo salarial y SLA.
                </p>
              </div>
              <div class="flex items-center gap-2 bg-slate-950/70 border border-slate-800 px-3.5 py-2 rounded-2xl text-xs w-full md:w-72">
                <span class="material-symbols-outlined text-slate-400 text-base">search</span>
                <input
                  type="text"
                  [(ngModel)]="tableSearch"
                  (ngModelChange)="currentPage.set(1)"
                  placeholder="Filtrar proceso o departamento..."
                  class="bg-transparent text-slate-100 placeholder:text-slate-500 w-full focus:outline-none text-xs" />
              </div>
            </div>

            <div class="overflow-x-auto">
              <table class="w-full text-left border-collapse">
                <thead>
                  <tr class="border-b border-slate-800/60 bg-slate-950/40 font-mono-badge text-[10px] uppercase text-slate-400 tracking-wider">
                    <th class="py-3.5 px-6 font-semibold">Tipología de Trámite</th>
                    <th class="py-3.5 px-4 font-semibold">Depto Principal</th>
                    <th class="py-3.5 px-4 font-semibold text-right">Volumen</th>
                    <th class="py-3.5 px-4 font-semibold text-right">TAT Promedio</th>
                    <th class="py-3.5 px-4 font-semibold text-right">Espera Promedio</th>
                    <th class="py-3.5 px-4 font-semibold text-right">Costo (Bs)</th>
                    <th class="py-3.5 px-4 font-semibold text-right">SLA Real</th>
                    <th class="py-3.5 px-4 font-semibold">Estado</th>
                    <th class="py-3.5 px-6 font-semibold text-center">Diseñador</th>
                  </tr>
                </thead>
                <tbody class="divide-y divide-slate-800/40 text-xs text-slate-200">
                  @for (t of pagedTramites(); track t.id) {
                    <tr class="hover:bg-slate-800/20 transition-colors">
                      <td class="py-4 px-6">
                        <div class="flex items-center gap-3">
                          <div class="p-2 rounded-xl bg-slate-950/60 border border-slate-800/60 flex items-center justify-center">
                            <span [class]="'material-symbols-outlined text-base ' + t.iconoColor">{{ t.icono }}</span>
                          </div>
                          <div>
                            <div class="font-bold text-slate-100">{{ t.nombre }}</div>
                            <div class="text-[11px] font-mono-data text-slate-400">{{ t.codigo }}</div>
                          </div>
                        </div>
                      </td>
                      <td class="py-4 px-4 font-medium text-slate-300">{{ t.depto }}</td>
                      <td class="py-4 px-4 text-right font-mono-data font-bold text-slate-100">{{ t.volumen }}</td>
                      <td class="py-4 px-4 text-right font-mono-data font-bold text-blue-400">{{ t.tiempoPromedio }}</td>
                      <td class="py-4 px-4 text-right font-mono-data text-amber-400">{{ t.tiempoEspera }}</td>
                      <td class="py-4 px-4 text-right font-mono-data text-slate-200">Bs {{ t.costoOperativoBs | number:'1.0-0' }}</td>
                      <td class="py-4 px-4 text-right font-mono-data font-bold text-slate-100">{{ t.cumplimientoSla }}</td>
                      <td class="py-4 px-4">
                        <span [class]="'inline-flex items-center gap-1.5 px-2.5 py-0.5 text-[10px] rounded-lg ' + t.estadoClase">
                          <span [class]="'w-1.5 h-1.5 rounded-full ' + t.dotColor"></span>
                          {{ t.estado }}
                        </span>
                      </td>
                      <td class="py-4 px-6 text-center">
                        <button
                          type="button"
                          (click)="inspectWorkflow(t)"
                          class="p-1.5 hover:bg-slate-800 rounded-lg text-slate-400 hover:text-blue-400 transition-colors cursor-pointer"
                          title="Abrir proyecto en Diseñador BPMN">
                          <span class="material-symbols-outlined text-lg">open_in_new</span>
                        </button>
                      </td>
                    </tr>
                  } @empty {
                    <tr>
                      <td colspan="9" class="py-8 text-center text-slate-500 text-xs">
                        No hay tipologías que coincidan con "{{ tableSearch }}".
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>

            <!-- Real Pagination Footer -->
            <div class="p-4 border-t border-slate-800/60 bg-slate-950/30 flex flex-wrap items-center justify-between gap-2 text-xs text-slate-400 font-mono-badge">
              <span>
                Mostrando {{ pagedTramites().length }} de {{ filteredTramites().length }} tipologías
                &bull; {{ m.kpis.volumenTotal }} trámites totales
              </span>
              @if (totalPages() > 1) {
                <div class="flex items-center gap-1.5">
                  <button
                    type="button"
                    (click)="prevPage()"
                    [disabled]="currentPage() <= 1"
                    class="px-2.5 py-1 bg-slate-800/80 border border-slate-700 disabled:opacity-40 rounded-lg text-slate-200 cursor-pointer">
                    Anterior
                  </button>
                  <span class="px-2">Pág. {{ currentPage() }} / {{ totalPages() }}</span>
                  <button
                    type="button"
                    (click)="nextPage()"
                    [disabled]="currentPage() >= totalPages()"
                    class="px-2.5 py-1 bg-slate-800/80 border border-slate-700 disabled:opacity-40 rounded-lg text-slate-200 cursor-pointer">
                    Siguiente
                  </button>
                </div>
              }
            </div>
          </div>
        }
      }

    <!-- Star Schema Cross-Filter & Drill-Through Drawer -->
    @if (drillThroughOpen()) {
      <div class="fixed inset-0 z-[110] flex justify-end bg-slate-950/70 backdrop-blur-sm" role="dialog" aria-modal="true" aria-label="Drill-Through de Expedientes BI">
        <div class="w-full max-w-2xl h-full bg-slate-900 border-l border-slate-800 shadow-2xl flex flex-col overflow-hidden">
          <div class="px-6 py-4 bg-slate-950 border-b border-slate-800 flex items-center justify-between">
            <div>
              <h3 class="text-sm font-black text-white">Drill-Through BI: {{ crossFilterLabel() || 'Todos los Trámites' }}</h3>
              <p class="text-[11px] text-slate-400">Vista tabular en vivo desde /api/bi/v1/fact/tramites</p>
            </div>
            <button type="button" (click)="drillThroughOpen.set(false)" class="px-3 py-1.5 rounded-xl bg-slate-800 text-slate-200 text-xs font-bold cursor-pointer">
              Cerrar
            </button>
          </div>
          <div class="flex-1 overflow-y-auto p-6 space-y-2">
            @for (row of drillThroughRows(); track row.tramiteId) {
              <div class="p-3.5 rounded-2xl border border-slate-800 bg-slate-950/70 flex items-center justify-between gap-3 text-xs">
                <div class="min-w-0">
                  <p class="font-bold text-slate-100 truncate">{{ row.politicaNombre }} · {{ row.codigoSeguimiento }}</p>
                  <p class="text-[11px] text-slate-400">
                    Prioridad: {{ row.prioridad }} · Ciclo: {{ row.duracionHoras }}h · Costo: Bs {{ row.costoTotalBob }}
                  </p>
                </div>
                <span class="px-2.5 py-1 rounded-full text-[10px] font-bold shrink-0"
                      [class]="row.slaBreached ? 'bg-rose-500/20 text-rose-300' : 'bg-emerald-500/20 text-emerald-300'">
                  {{ row.estado }}
                </span>
              </div>
            } @empty {
              <p class="text-xs text-slate-500 text-center py-10">No hay expedientes para el filtro seleccionado.</p>
            }
          </div>
        </div>
      </div>
    }
    </div>
  `
})
export class FlowpulseDashboardComponent implements OnInit {
  flowService = inject(FlowPulseService);
  private readonly biSvc = inject(BiSemanticService);
  private router = inject(Router);

  metrics = this.flowService.data;
  biKpis = signal<BiKpisSummary | null>(null);
  selectedPoliticaId = 'all';
  selectedCluster = 'all';
  selectedPrioridad = 'all';
  fromDate = '';
  toDate = '';
  slaHorasMeta = 24;
  tableSearch = '';
  currentPage = signal(1);
  readonly pageSize = 5;

  drillThroughOpen = signal(false);
  crossFilterLabel = signal<string | null>(null);
  drillThroughRows = signal<any[]>([]);

  filteredTramites = computed(() => {
    const list = this.metrics()?.tramitesDesglose || [];
    const query = this.tableSearch.toLowerCase().trim();
    if (!query) return list;
    return list.filter(item =>
      item.nombre.toLowerCase().includes(query) ||
      item.depto.toLowerCase().includes(query) ||
      item.codigo.toLowerCase().includes(query)
    );
  });

  totalPages = computed(() => Math.max(1, Math.ceil(this.filteredTramites().length / this.pageSize)));

  pagedTramites = computed(() => {
    const start = (this.currentPage() - 1) * this.pageSize;
    return this.filteredTramites().slice(start, start + this.pageSize);
  });

  weeklyChartOptions = computed<EChartsOption | null>(() => {
    const evo = this.metrics()?.evolucionSemanas;
    if (!evo || !evo.semanas || evo.semanas.length === 0) return null;

    return {
      tooltip: { trigger: 'axis', axisPointer: { type: 'cross' } },
      legend: {
        data: ['TAT Promedio (h)', 'Trámites Completados'],
        textStyle: { color: '#94a3b8', fontSize: 11 },
        top: 0,
      },
      grid: { left: 48, right: 48, top: 36, bottom: 28 },
      xAxis: {
        type: 'category',
        data: evo.semanas,
        axisLabel: { color: '#94a3b8', fontSize: 10 },
        axisLine: { lineStyle: { color: '#334155' } },
      },
      yAxis: [
        {
          type: 'value',
          name: 'Horas',
          nameTextStyle: { color: '#94a3b8', fontSize: 10 },
          axisLabel: { color: '#94a3b8', fontSize: 10 },
          splitLine: { lineStyle: { color: 'rgba(148,163,184,0.1)' } },
        },
        {
          type: 'value',
          name: 'Trámites',
          nameTextStyle: { color: '#94a3b8', fontSize: 10 },
          axisLabel: { color: '#94a3b8', fontSize: 10 },
          splitLine: { show: false },
        },
      ],
      series: [
        {
          name: 'TAT Promedio (h)',
          type: 'line',
          smooth: true,
          yAxisIndex: 0,
          data: evo.tatHoras,
          itemStyle: { color: '#60a5fa' },
          areaStyle: { color: 'rgba(59, 130, 246, 0.15)' },
        },
        {
          name: 'Trámites Completados',
          type: 'bar',
          yAxisIndex: 1,
          barMaxWidth: 28,
          data: evo.tramitesCompletados,
          itemStyle: { color: '#10b981', borderRadius: [6, 6, 0, 0] },
        },
      ],
    };
  });

  ngOnInit(): void {
    this.aplicarFiltros();
  }

  aplicarFiltros(): void {
    this.currentPage.set(1);
    this.flowService.loadMetrics({
      politicaId: this.selectedPoliticaId,
      cluster: this.selectedCluster,
      slaHorasMeta: this.slaHorasMeta,
    });
    this.biSvc.getKpisSummary({
      from: this.fromDate || undefined,
      to: this.toDate || undefined,
      politicaId: this.selectedPoliticaId !== 'all' ? this.selectedPoliticaId : undefined,
      prioridad: this.selectedPrioridad !== 'all' ? this.selectedPrioridad : undefined,
    }).subscribe({
      next: (res) => this.biKpis.set(res),
      error: () => {}
    });
  }

  resetearFiltros(): void {
    this.selectedPoliticaId = 'all';
    this.selectedCluster = 'all';
    this.selectedPrioridad = 'all';
    this.fromDate = '';
    this.toDate = '';
    this.slaHorasMeta = 24;
    this.tableSearch = '';
    this.crossFilterLabel.set(null);
    this.aplicarFiltros();
  }

  onWeeklyChartClick(evt: any): void {
    const label = evt?.name ? `Cohorte ${evt.name}` : 'Selección en Gráfico';
    this.abrirDrillThrough(label);
  }

  abrirDrillThrough(label: string): void {
    this.crossFilterLabel.set(label);
    this.drillThroughOpen.set(true);
    this.biSvc.getFactTramites({
      from: this.fromDate || undefined,
      to: this.toDate || undefined,
      politicaId: this.selectedPoliticaId !== 'all' ? this.selectedPoliticaId : undefined,
      prioridad: this.selectedPrioridad !== 'all' ? this.selectedPrioridad : undefined,
      size: 200,
    }).subscribe({
      next: (rows) => this.drillThroughRows.set(rows || []),
      error: () => this.drillThroughRows.set([])
    });
  }

  exportarStarSchemaCsv(): void {
    this.biSvc.downloadDatasetCsv('/fact/tramites', {
      from: this.fromDate,
      to: this.toDate,
      politicaId: this.selectedPoliticaId !== 'all' ? this.selectedPoliticaId : '',
      prioridad: this.selectedPrioridad !== 'all' ? this.selectedPrioridad : '',
    }).subscribe({
      next: (blob) => this.triggerDownload(blob, `smartflow-fact-tramites-${Date.now()}.csv`),
    });
  }

  tatProgressPct(tat: number, meta: number): number {
    if (!meta || meta <= 0) return 0;
    return Math.min(100, Math.round((tat / meta) * 100));
  }

  pctVolume(part: number, total: number): number {
    if (!total || total <= 0) return 0;
    return Math.round((part / total) * 1000) / 10;
  }

  minPct(val: number): number {
    return Math.min(100, Math.max(0, Math.round(val)));
  }

  deptBarWidth(d: DepartmentCycleTime): number {
    const val = this.flowService.activeMetricView() === 'total' ? d.tiempoTotal : d.tiempoEspera;
    if (!d.metaSla || d.metaSla <= 0) return 0;
    return Math.min(100, Math.round((val / d.metaSla) * 1000) / 10);
  }

  prevPage(): void {
    if (this.currentPage() > 1) this.currentPage.update(p => p - 1);
  }

  nextPage(): void {
    if (this.currentPage() < this.totalPages()) this.currentPage.update(p => p + 1);
  }

  gestionarAlerta(alerta: BottleneckAlert): void {
    this.router.navigate(['/funcionario'], { queryParams: { tab: 'bandeja' } });
  }

  verTracking(alerta: BottleneckAlert): void {
    const code = alerta.codigoRaw || alerta.id;
    this.router.navigate(['/tracking', code]);
  }

  inspectWorkflow(item: TramiteBreakdownItem): void {
    if (item.proyectoId) {
      this.router.navigate(['/designer/editor'], {
        queryParams: {
          projectId: item.proyectoId,
          projectName: item.proyectoNombre || item.nombre,
        },
      });
    } else {
      this.router.navigate(['/designer']);
    }
  }

  exportarJSON(): void {
    const payload = this.metrics();
    if (!payload) return;
    const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' });
    this.triggerDownload(blob, `flowpulse-resumen-${Date.now()}.json`);
  }

  exportarCSV(): void {
    const m = this.metrics();
    if (!m) return;
    const lines: string[] = [
      'Seccion,Nombre,Detalle,Volumen,TAT_Promedio_h,Espera_h,Toque_h,SLA_Porcentaje,Costo_Bs,Estado',
    ];
    for (const d of m.departamentos) {
      lines.push(
        `"Departamento","${d.nombre}","Activos:${d.casosActivos}",${d.ejecucionesTotal},${d.tiempoTotal},${d.tiempoEspera},${d.tiempoToque},${d.slaPorcentaje}%,${d.presupuesto},"${d.slaEstado}"`
      );
    }
    for (const t of m.tramitesDesglose) {
      lines.push(
        `"Tipologia","${t.nombre}","${t.depto}",${t.volumen},${t.tiempoPromedioVal},"${t.tiempoEspera}","",${t.cumplimientoSlaVal}%,${t.costoOperativoBs},"${t.estado}"`
      );
    }
    const blob = new Blob(['\uFEFF' + lines.join('\n')], { type: 'text/csv;charset=utf-8;' });
    this.triggerDownload(blob, `flowpulse-metricas-${Date.now()}.csv`);
  }

  private triggerDownload(blob: Blob, filename: string): void {
    const url = window.URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    window.URL.revokeObjectURL(url);
  }
}
