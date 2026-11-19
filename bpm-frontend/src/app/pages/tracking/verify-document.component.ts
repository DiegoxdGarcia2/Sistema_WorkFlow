import { Component, OnInit, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../../environments/environment';

@Component({
  selector: 'app-verify-document',
  standalone: true,
  imports: [CommonModule, FormsModule, RouterLink],
  template: `
    <div class="min-h-screen bg-slate-950 text-slate-100 p-6 md:p-12 flex flex-col items-center">
      <div class="w-full max-w-3xl space-y-6">
        <div class="flex items-center justify-between">
          <div class="flex items-center gap-3">
            <div class="w-11 h-11 rounded-2xl bg-gradient-to-br from-emerald-500 to-indigo-600 flex items-center justify-center text-white shadow-xl">
              <span class="material-symbols-outlined text-2xl">verified_user</span>
            </div>
            <div>
              <h1 class="text-2xl font-black tracking-tight text-white">Verificador Criptográfico de Documentos</h1>
              <p class="text-xs text-slate-400">Comprueba la autenticidad e integridad SHA-256 de resoluciones emitidas por BPM Inteligente</p>
            </div>
          </div>
          <a routerLink="/tracking" class="px-4 py-2 rounded-xl bg-slate-900 border border-slate-800 text-xs font-bold text-slate-300 hover:text-white">
            ← Ir a Tracking
          </a>
        </div>

        <!-- BUSCADOR POR HASH / QR ID -->
        <div class="p-6 rounded-3xl border border-white/10 bg-slate-900/60 backdrop-blur-xl space-y-4">
          <label class="block text-[10px] font-black uppercase tracking-widest text-slate-400">Código QR / ID de Documento / Huella SHA-256</label>
          <div class="flex gap-3">
            <input [(ngModel)]="queryInput" (keyup.enter)="verificar()"
                   placeholder="Pega el hash SHA-256 o el ID escaneado del código QR..."
                   class="flex-1 px-4 py-3 rounded-2xl bg-slate-950 border border-slate-800 text-xs font-mono text-slate-200 outline-none focus:border-indigo-500">
            <button (click)="verificar()" [disabled]="loading() || !queryInput.trim()"
                    class="px-6 py-3 rounded-2xl bg-indigo-600 hover:bg-indigo-500 text-xs font-black text-white disabled:opacity-40 cursor-pointer">
              {{ loading() ? 'Verificando...' : 'Verificar' }}
            </button>
          </div>

          <!-- SUBIR PDF LOCAL PARA HASH EN NAVEGADOR -->
          <div class="pt-3 border-t border-slate-800/60 flex flex-wrap items-center justify-between gap-3">
            <span class="text-xs text-slate-400">¿Tienes el archivo PDF descargado? Calcula su huella SHA-256 localmente sin subirlo:</span>
            <label class="px-4 py-2 rounded-xl bg-emerald-500/15 hover:bg-emerald-500/25 border border-emerald-500/30 text-emerald-300 text-xs font-bold cursor-pointer inline-flex items-center gap-1.5">
              <span class="material-symbols-outlined text-sm">picture_as_pdf</span>
              Seleccionar PDF Local
              <input type="file" accept=".pdf,application/pdf" class="hidden" (change)="onLocalPdfSelected($event)">
            </label>
          </div>
        </div>

        <!-- RESULTADO -->
        @if (result(); as res) {
          <div class="p-7 rounded-3xl border shadow-2xl space-y-5"
               [class]="res.valid
                 ? 'bg-emerald-500/10 border-emerald-500/30'
                 : 'bg-red-500/10 border-red-500/30'">
            <div class="flex items-center gap-4">
              <div class="w-12 h-12 rounded-2xl flex items-center justify-center"
                   [class]="res.valid ? 'bg-emerald-500/20 text-emerald-300' : 'bg-red-500/20 text-red-300'">
                <span class="material-symbols-outlined text-2xl">{{ res.valid ? 'verified' : 'gpp_bad' }}</span>
              </div>
              <div>
                <h2 class="text-lg font-black" [class]="res.valid ? 'text-emerald-300' : 'text-red-300'">
                  {{ res.valid ? 'DOCUMENTO OFICIAL VERIFICADO' : 'NO VERIFICADO / SIN REGISTRO OFICIAL' }}
                </h2>
                <p class="text-xs text-slate-300">{{ res.mensaje }}</p>
              </div>
            </div>

            @if (res.valid) {
              <div class="grid grid-cols-1 md:grid-cols-2 gap-4 text-xs bg-slate-950/60 p-5 rounded-2xl border border-white/5">
                <div><span class="text-slate-500 block text-[10px] uppercase font-bold">Documento</span><strong class="text-white">{{ res.nombreOriginal }} (v{{ res.version }})</strong></div>
                <div><span class="text-slate-500 block text-[10px] uppercase font-bold">Código de Trámite</span><strong class="text-indigo-300 font-mono">{{ res.codigoSeguimiento || res.tramiteId }}</strong></div>
                <div><span class="text-slate-500 block text-[10px] uppercase font-bold">Emitido Por</span><strong class="text-white">{{ res.autor || 'Sistema BPM' }}</strong></div>
                <div><span class="text-slate-500 block text-[10px] uppercase font-bold">Fecha Emisión</span><strong class="text-white">{{ res.timestamp | date:'dd MMM yyyy HH:mm:ss' }}</strong></div>
                <div class="md:col-span-2"><span class="text-slate-500 block text-[10px] uppercase font-bold">Hash SHA-256 Oficial</span><code class="text-[11px] text-emerald-300 break-all">{{ res.sha256Hash }}</code></div>
              </div>

              @if (res.firmantes?.length) {
                <div class="bg-slate-950/60 p-5 rounded-2xl border border-white/5 space-y-2">
                  <h3 class="text-[10px] font-black uppercase tracking-widest text-slate-400">Firmas Electrónicas Estampadas</h3>
                  @for (f of res.firmantes; track f.hashFirma) {
                    <div class="flex flex-wrap items-center justify-between text-xs py-2 border-b border-slate-800/60 last:border-0">
                      <div>
                        <strong class="text-white">{{ f.nombre }}</strong>
                        <span class="text-slate-400 ml-2">({{ f.actividad }})</span>
                      </div>
                      <code class="text-[10px] text-emerald-300">{{ f.hashFirma.substring(0, 20) }}...</code>
                    </div>
                  }
                </div>
              }
            }
          </div>
        }
      </div>
    </div>
  `,
})
export class VerifyDocumentComponent implements OnInit {
  private route = inject(ActivatedRoute);
  private http = inject(HttpClient);

  queryInput = '';
  loading = signal(false);
  result = signal<any>(null);

  ngOnInit(): void {
    this.route.paramMap.subscribe((params) => {
      const hashOrId = params.get('sha256');
      if (hashOrId) {
        this.queryInput = hashOrId;
        this.verificar();
      }
    });
  }

  verificar(): void {
    const q = this.queryInput.trim();
    if (!q) return;
    this.loading.set(true);
    this.http.get<any>(`${environment.apiUrl}/tramites/verify-document/${encodeURIComponent(q)}`).subscribe({
      next: (res) => {
        this.result.set(res);
        this.loading.set(false);
      },
      error: (err) => {
        this.result.set({ valid: false, mensaje: err.error?.message || 'Error consultando el verificador.' });
        this.loading.set(false);
      },
    });
  }

  async onLocalPdfSelected(event: Event): Promise<void> {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    if (!file) return;
    const buffer = await file.arrayBuffer();
    const digest = await crypto.subtle.digest('SHA-256', buffer);
    const hashArray = Array.from(new Uint8Array(digest));
    this.queryInput = hashArray.map((b) => b.toString(16).padStart(2, '0')).join('');
    this.verificar();
  }
}
