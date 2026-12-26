import { Component, OnInit, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { DomSanitizer, SafeResourceUrl } from '@angular/platform-browser';
import {
  BiApiKeyMeta,
  BiSchemaTable,
  BiSemanticService,
} from '../../services/bi-semantic.service';
import { AuthService } from '../../services/auth.service';
import { ConfirmDialogService } from '../../services/confirm-dialog.service';
import { environment } from '../../../environments/environment';

@Component({
  selector: 'app-powerbi-studio',
  standalone: true,
  imports: [CommonModule, FormsModule],
  template: `
    <div class="space-y-8 text-slate-100 pb-16">
      <!-- Top Action Banner -->
      <div class="rounded-3xl border border-amber-500/25 bg-gradient-to-br from-slate-900/90 via-slate-900/70 to-amber-950/20 p-6 md:p-8 shadow-2xl flex flex-col lg:flex-row lg:items-center justify-between gap-6">
        <div class="space-y-2 max-w-2xl">
          <div class="inline-flex items-center gap-2 px-3 py-1 rounded-full bg-amber-500/15 border border-amber-500/30 text-amber-300 text-[10px] font-black uppercase tracking-widest">
            <span class="material-symbols-outlined text-[14px]">hub</span>
            Conector Nativo Power BI Desktop &amp; Microsoft Fabric
          </div>
          <h2 class="text-2xl font-black tracking-tight text-white">Power BI Studio &amp; Esquema Estrella</h2>
          <p class="text-xs text-slate-300 leading-relaxed">
            Conecta Power BI Desktop directamente a las 7 tablas Fact/Dim de SmartFlow vía REST Autenticado con
            <code class="px-1.5 py-0.5 rounded bg-slate-800 text-amber-300">X-BI-Api-Key</code>, descarga el Starter Kit
            (<code class="text-sky-300">.pq</code>, <code class="text-sky-300">.pbids</code>, medidas DAX) o incrusta tu reporte publicado aquí mismo.
          </p>
        </div>

        <div class="flex flex-wrap items-center gap-3 shrink-0">
          <button
            type="button"
            (click)="descargarStarterKit()"
            [disabled]="downloadingKit()"
            class="px-5 py-3 rounded-2xl bg-amber-500 hover:bg-amber-400 disabled:opacity-50 text-slate-950 font-black text-xs uppercase tracking-wider shadow-lg shadow-amber-500/20 flex items-center gap-2 transition-all cursor-pointer">
            <span class="material-symbols-outlined text-[18px]">download</span>
            {{ downloadingKit() ? 'Generando ZIP...' : 'Descargar Power BI Starter Kit (.zip)' }}
          </button>
        </div>
      </div>

      @if (bannerMsg()) {
        <div class="px-5 py-3 rounded-2xl border border-emerald-500/30 bg-emerald-500/10 text-emerald-200 text-xs font-semibold flex items-center justify-between">
          <span>{{ bannerMsg() }}</span>
          <button type="button" (click)="bannerMsg.set(null)" class="underline text-[11px] cursor-pointer">Cerrar</button>
        </div>
      }

      <!-- Grid: API Keys + Power BI Embed Config -->
      <div class="grid grid-cols-1 lg:grid-cols-12 gap-6">
        <!-- BI API Keys (Administrators) -->
        <section class="lg:col-span-6 rounded-3xl border border-slate-800 bg-slate-900/60 p-6 shadow-xl space-y-5">
          <div class="flex items-center justify-between">
            <div>
              <h3 class="text-base font-black text-white flex items-center gap-2">
                <span class="material-symbols-outlined text-amber-400 text-[20px]">vpn_key</span>
                BI API Keys (X-BI-Api-Key)
              </h3>
              <p class="text-[11px] text-slate-400 mt-0.5">Tokens dedicados de solo lectura aislados por tenant para Power Query M.</p>
            </div>
          </div>

          @if (isAdmin()) {
            <div class="flex flex-col sm:flex-row gap-2">
              <input
                type="text"
                [(ngModel)]="newKeyName"
                placeholder="Ej. Power BI Gerencia SLA"
                class="flex-1 px-3.5 py-2.5 rounded-xl bg-slate-950 border border-slate-700 text-xs text-slate-100 focus:outline-none focus:border-amber-500" />
              <select
                [(ngModel)]="newKeyDays"
                class="px-3 py-2.5 rounded-xl bg-slate-950 border border-slate-700 text-xs text-slate-200">
                <option [ngValue]="90">90 días</option>
                <option [ngValue]="365">1 año</option>
                <option [ngValue]="730">2 años</option>
              </select>
              <button
                type="button"
                (click)="crearApiKey()"
                [disabled]="!newKeyName.trim() || creatingKey()"
                class="px-4 py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 disabled:opacity-40 text-white text-xs font-bold cursor-pointer shrink-0">
                {{ creatingKey() ? 'Creando...' : '+ Generar Key' }}
              </button>
            </div>
          } @else {
            <p class="text-xs text-slate-400 bg-slate-950/60 border border-slate-800 rounded-xl p-3">
              Solo usuarios con rol <strong class="text-slate-200">ADMINISTRADOR</strong> pueden emitir o revocar BI API Keys.
            </p>
          }

          @if (createdPlaintextKey(); as plain) {
            <div class="p-4 rounded-2xl border border-emerald-500/40 bg-emerald-950/30 space-y-2">
              <p class="text-xs font-black text-emerald-300">Copia tu BI API Key ahora (no se volverá a mostrar):</p>
              <div class="flex items-center gap-2">
                <code class="flex-1 px-3 py-2 rounded-xl bg-slate-950 border border-emerald-500/30 text-emerald-200 font-mono text-xs break-all">
                  {{ plain }}
                </code>
                <button
                  type="button"
                  (click)="copiarTexto(plain, 'BI API Key copiada al portapapeles')"
                  class="px-3 py-2 rounded-xl bg-emerald-600 hover:bg-emerald-500 text-white text-xs font-bold cursor-pointer">
                  Copiar
                </button>
              </div>
            </div>
          }

          <div class="space-y-2 max-h-64 overflow-y-auto pr-1">
            @for (k of apiKeys(); track k.id) {
              <div class="p-3 rounded-2xl border border-slate-800 bg-slate-950/60 flex items-center justify-between gap-3">
                <div class="min-w-0">
                  <div class="flex items-center gap-2">
                    <span class="text-xs font-bold text-slate-100 truncate">{{ k.nombre }}</span>
                    <span
                      class="px-2 py-0.5 rounded-full text-[9px] font-black uppercase"
                      [class]="k.activo ? 'bg-emerald-500/15 text-emerald-300' : 'bg-rose-500/15 text-rose-300'">
                      {{ k.activo ? 'Activa' : 'Revocada' }}
                    </span>
                  </div>
                  <p class="text-[10px] font-mono text-slate-400 mt-0.5">
                    {{ k.keyPrefix }}... · Expira: {{ k.expiraEn ? (k.expiraEn | date:'shortDate') : 'N/A' }}
                  </p>
                </div>
                @if (isAdmin() && k.activo) {
                  <button
                    type="button"
                    (click)="revocarApiKey(k)"
                    class="px-3 py-1.5 rounded-lg border border-rose-500/30 text-rose-300 hover:bg-rose-600 hover:text-white text-[10px] font-bold cursor-pointer shrink-0">
                    Revocar
                  </button>
                }
              </div>
            } @empty {
              <p class="text-xs text-slate-500 italic py-4 text-center">No hay BI API Keys emitidas todavía.</p>
            }
          </div>
        </section>

        <!-- Power BI Embedded Config -->
        <section class="lg:col-span-6 rounded-3xl border border-slate-800 bg-slate-900/60 p-6 shadow-xl space-y-5">
          <div>
            <h3 class="text-base font-black text-white flex items-center gap-2">
              <span class="material-symbols-outlined text-sky-400 text-[20px]">analytics</span>
              Power BI Embedded Viewer
            </h3>
            <p class="text-[11px] text-slate-400 mt-0.5">
              Incrusta un reporte publicado en <code class="text-sky-300">app.powerbi.com</code> o <code class="text-sky-300">app.fabric.microsoft.com</code>.
            </p>
          </div>

          <div class="space-y-3">
            <div class="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <div>
                <label class="block text-[10px] font-bold text-slate-400 uppercase mb-1">Nombre del Reporte</label>
                <input
                  type="text"
                  [(ngModel)]="reportName"
                  [readonly]="!isAdmin()"
                  placeholder="Tablero Ejecutivo BPM"
                  class="w-full px-3 py-2 rounded-xl bg-slate-950 border border-slate-700 text-xs text-slate-100" />
              </div>
              <div>
                <label class="block text-[10px] font-bold text-slate-400 uppercase mb-1">Workspace</label>
                <input
                  type="text"
                  [(ngModel)]="workspaceName"
                  [readonly]="!isAdmin()"
                  placeholder="Operaciones"
                  class="w-full px-3 py-2 rounded-xl bg-slate-950 border border-slate-700 text-xs text-slate-100" />
              </div>
            </div>

            <div>
              <label class="block text-[10px] font-bold text-slate-400 uppercase mb-1">URL Embed Segura (HTTPS Power BI / Fabric)</label>
              <input
                type="url"
                [(ngModel)]="embedUrlInput"
                [readonly]="!isAdmin()"
                placeholder="https://app.powerbi.com/reportEmbed?reportId=..."
                class="w-full px-3 py-2.5 rounded-xl bg-slate-950 border border-slate-700 text-xs text-slate-100 focus:outline-none focus:border-sky-500" />
            </div>

            @if (embedError()) {
              <p class="text-xs text-rose-400 font-semibold">{{ embedError() }}</p>
            }

            @if (isAdmin()) {
              <div class="flex justify-end">
                <button
                  type="button"
                  (click)="guardarConfiguracionEmbed()"
                  [disabled]="savingEmbed()"
                  class="px-4 py-2 rounded-xl bg-sky-600 hover:bg-sky-500 disabled:opacity-40 text-white text-xs font-bold cursor-pointer">
                  {{ savingEmbed() ? 'Guardando...' : 'Guardar Configuración Embed' }}
                </button>
              </div>
            }
          </div>
        </section>
      </div>

      <!-- Embedded Iframe Viewer -->
      @if (safeEmbedUrl(); as safeUrl) {
        <section class="rounded-3xl border border-sky-500/30 bg-slate-900/70 overflow-hidden shadow-2xl">
          <div class="px-6 py-3 bg-slate-950/90 border-b border-slate-800 flex items-center justify-between">
            <div>
              <h4 class="text-sm font-black text-white">{{ reportName || 'Power BI Report' }}</h4>
              <p class="text-[10px] text-slate-400">{{ workspaceName || 'Power BI Service' }}</p>
            </div>
            <span class="px-2.5 py-1 rounded-full bg-sky-500/15 text-sky-300 text-[10px] font-bold">Sandbox Iframe Seguro</span>
          </div>
          <iframe
            [src]="safeUrl"
            title="Power BI Embedded Report"
            class="w-full h-[580px] border-0 bg-white"
            sandbox="allow-scripts allow-same-origin allow-popups allow-forms"
            allowfullscreen="true">
          </iframe>
        </section>
      }

      <!-- Star Schema Catalog Explorer -->
      <section class="rounded-3xl border border-slate-800 bg-slate-900/60 p-6 shadow-xl space-y-5">
        <div class="flex items-center justify-between flex-wrap gap-3">
          <div>
            <h3 class="text-base font-black text-white">Catálogo Semántico en Esquema Estrella (/api/bi/v1/*)</h3>
            <p class="text-xs text-slate-400">Copia los endpoints JSON o descarga CSV instantáneo para inspección.</p>
          </div>
          <span class="text-[10px] font-mono text-slate-400 bg-slate-950 px-3 py-1 rounded-full border border-slate-800">
            {{ tables().length }} tablas Fact / Dim
          </span>
        </div>

        <div class="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
          @for (tbl of tables(); track tbl.name) {
            <div class="p-4 rounded-2xl border border-slate-800 bg-slate-950/70 flex flex-col justify-between gap-3">
              <div>
                <div class="flex items-center justify-between gap-2">
                  <span class="font-mono text-xs font-black text-white">{{ tbl.name }}</span>
                  <span
                    class="px-2 py-0.5 rounded-md text-[9px] font-black uppercase"
                    [class]="tbl.kind === 'FACT' ? 'bg-indigo-500/20 text-indigo-300' : 'bg-sky-500/20 text-sky-300'">
                    {{ tbl.kind }}
                  </span>
                </div>
                <p class="text-[11px] text-slate-400 mt-1.5 leading-relaxed">{{ tbl.description }}</p>
                <div class="mt-3 flex flex-wrap gap-1">
                  @for (col of tbl.columns.slice(0, 7); track col) {
                    <span class="px-1.5 py-0.5 rounded bg-slate-800 text-slate-300 font-mono text-[9px]">{{ col }}</span>
                  }
                  @if (tbl.columns.length > 7) {
                    <span class="px-1.5 py-0.5 rounded bg-slate-800/60 text-slate-400 text-[9px]">+{{ tbl.columns.length - 7 }}</span>
                  }
                </div>
              </div>

              <div class="flex items-center justify-between gap-2 pt-3 border-t border-slate-800/80">
                <button
                  type="button"
                  (click)="copiarEndpoint(tbl.name)"
                  class="text-[10px] font-bold text-indigo-300 hover:text-indigo-200 cursor-pointer flex items-center gap-1">
                  <span class="material-symbols-outlined text-[14px]">content_copy</span>
                  Copiar URL REST
                </button>
                <button
                  type="button"
                  (click)="descargarCsvTabla(tbl.name)"
                  class="px-2.5 py-1 rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-200 text-[10px] font-bold cursor-pointer">
                  CSV
                </button>
              </div>
            </div>
          }
        </div>
      </section>
    </div>
  `,
})
export class PowerbiStudioComponent implements OnInit {
  private readonly biSvc = inject(BiSemanticService);
  private readonly auth = inject(AuthService);
  private readonly sanitizer = inject(DomSanitizer);
  private readonly confirmDialog = inject(ConfirmDialogService);

  readonly tables = signal<BiSchemaTable[]>([]);
  readonly apiKeys = signal<BiApiKeyMeta[]>([]);
  readonly createdPlaintextKey = signal<string | null>(null);
  readonly safeEmbedUrl = signal<SafeResourceUrl | null>(null);
  readonly embedError = signal<string | null>(null);
  readonly bannerMsg = signal<string | null>(null);

  readonly downloadingKit = signal(false);
  readonly creatingKey = signal(false);
  readonly savingEmbed = signal(false);

  newKeyName = '';
  newKeyDays = 365;
  embedUrlInput = '';
  reportName = 'Tablero Ejecutivo SmartFlow';
  workspaceName = 'Workspace Corporativo';

  isAdmin(): boolean {
    return this.auth.usuario()?.rol === 'ADMINISTRADOR';
  }

  ngOnInit(): void {
    this.biSvc.getSchema().subscribe({
      next: (cat) => this.tables.set(cat?.tables || []),
    });

    if (this.isAdmin()) {
      this.cargarKeys();
    }

    this.biSvc.getPowerBiConfig().subscribe({
      next: (cfg) => {
        if (cfg) {
          this.embedUrlInput = cfg.embedUrl || '';
          this.reportName = cfg.reportName || this.reportName;
          this.workspaceName = cfg.workspaceName || this.workspaceName;
          this.applySafeEmbedUrl(this.embedUrlInput);
        }
      },
    });
  }

  private cargarKeys(): void {
    this.biSvc.listApiKeys().subscribe({
      next: (list) => this.apiKeys.set(list || []),
    });
  }

  crearApiKey(): void {
    if (!this.newKeyName.trim() || this.creatingKey()) return;
    this.creatingKey.set(true);
    this.biSvc.createApiKey(this.newKeyName.trim(), this.newKeyDays).subscribe({
      next: (created) => {
        this.creatingKey.set(false);
        this.newKeyName = '';
        this.createdPlaintextKey.set(created.plaintextKey || null);
        this.cargarKeys();
      },
      error: (err) => {
        this.creatingKey.set(false);
        this.confirmDialog.alert(err?.error?.message || 'Error creando BI API Key.', 'Error', 'danger');
      },
    });
  }

  async revocarApiKey(k: BiApiKeyMeta): Promise<void> {
    const ok = await this.confirmDialog.confirm({
      title: 'Revocar BI API Key',
      message: `¿Revocar la llave '${k.nombre}' (${k.keyPrefix}...)? Los tableros de Power BI que la usen perderán acceso de inmediato.`,
      tone: 'danger',
      confirmLabel: 'Revocar',
    });
    if (!ok) return;
    this.biSvc.revokeApiKey(k.id).subscribe({
      next: () => {
        this.bannerMsg.set(`BI API Key '${k.nombre}' revocada.`);
        this.cargarKeys();
      },
    });
  }

  guardarConfiguracionEmbed(): void {
    this.embedError.set(null);
    const trimmed = (this.embedUrlInput || '').trim();
    if (!this.isValidPowerBiUrl(trimmed)) {
      this.embedError.set('Solo se permiten URLs https://app.powerbi.com/ o https://app.fabric.microsoft.com/.');
      return;
    }

    this.savingEmbed.set(true);
    this.biSvc.savePowerBiConfig({
      embedUrl: trimmed,
      reportName: this.reportName,
      workspaceName: this.workspaceName,
      autoRefreshMinutes: 15,
    }).subscribe({
      next: (saved) => {
        this.savingEmbed.set(false);
        this.applySafeEmbedUrl(saved.embedUrl);
        this.bannerMsg.set('Configuración Power BI Embedded guardada correctamente.');
      },
      error: (err) => {
        this.savingEmbed.set(false);
        this.embedError.set(err?.error?.message || 'No se pudo guardar la configuración Power BI.');
      },
    });
  }

  isValidPowerBiUrl(url: string): boolean {
    if (!url) return true;
    return url.startsWith('https://app.powerbi.com/') || url.startsWith('https://app.fabric.microsoft.com/');
  }

  private applySafeEmbedUrl(url: string): void {
    const trimmed = (url || '').trim();
    if (trimmed && this.isValidPowerBiUrl(trimmed)) {
      this.safeEmbedUrl.set(this.sanitizer.bypassSecurityTrustResourceUrl(trimmed));
    } else {
      this.safeEmbedUrl.set(null);
    }
  }

  descargarStarterKit(): void {
    this.downloadingKit.set(true);
    const apiBase = environment.apiUrl.replace(/\/api\/?$/, '');
    this.biSvc.downloadStarterKitZip(apiBase).subscribe({
      next: (blob) => {
        this.downloadingKit.set(false);
        this.triggerBlobDownload(blob, 'SmartFlow_PowerBI_Starter_Kit.zip');
        this.bannerMsg.set('Power BI Starter Kit (.pq, .pbids, DAX, README) descargado.');
      },
      error: () => {
        this.downloadingKit.set(false);
        this.confirmDialog.alert('No se pudo descargar el Starter Kit de Power BI.', 'Error', 'danger');
      },
    });
  }

  descargarCsvTabla(tableName: string): void {
    const endpoint = this.resolveEndpointForTable(tableName);
    this.biSvc.downloadDatasetCsv(endpoint).subscribe({
      next: (blob) => this.triggerBlobDownload(blob, `${tableName}.csv`),
    });
  }

  copiarEndpoint(tableName: string): void {
    const endpoint = `${this.biSvc.baseUrl}${this.resolveEndpointForTable(tableName)}?size=5000`;
    this.copiarTexto(endpoint, `Endpoint ${tableName} copiado al portapapeles`);
  }

  private resolveEndpointForTable(tableName: string): string {
    if (tableName.startsWith('fact_')) return `/fact/${tableName.substring(5)}`;
    if (tableName.startsWith('dim_')) return `/dim/${tableName.substring(4)}`;
    return '/kpis/summary';
  }

  copiarTexto(text: string, msg: string): void {
    if (typeof navigator !== 'undefined' && navigator.clipboard) {
      navigator.clipboard.writeText(text).then(() => this.bannerMsg.set(msg));
    }
  }

  private triggerBlobDownload(blob: Blob, filename: string): void {
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename;
    a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }
}
