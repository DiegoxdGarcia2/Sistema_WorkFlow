import {
  Component,
  OnChanges,
  OnDestroy,
  SimpleChanges,
  inject,
  input,
  output,
  signal
} from '@angular/core';
import { CommonModule } from '@angular/common';
import { DomSanitizer, SafeResourceUrl } from '@angular/platform-browser';
import { Router } from '@angular/router';
import { OnlyOfficeService, CategoriaPreview } from '../../services/onlyoffice.service';
import { AuthService } from '../../services/auth.service';
import { environment } from '../../../environments/environment';

@Component({
  selector: 'app-documento-preview',
  standalone: true,
  imports: [CommonModule],
  template: `
    <div class="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-950/85 backdrop-blur-md animate-in fade-in duration-200"
         (click)="cerrar()">
      <div class="w-full max-w-6xl h-[88vh] rounded-3xl bg-slate-900 border border-slate-700/70 shadow-[0_0_60px_rgba(0,0,0,0.85)] flex flex-col overflow-hidden"
           (click)="$event.stopPropagation()">

        <!-- HEADER -->
        <div class="px-6 py-4 bg-slate-950/70 border-b border-slate-800 flex items-center justify-between gap-4">
          <div class="flex items-center gap-3 min-w-0">
            <div class="w-10 h-10 rounded-xl bg-indigo-500/15 border border-indigo-500/30 text-indigo-400 flex items-center justify-center shrink-0">
              <span class="material-symbols-outlined text-xl">
                @switch (categoria()) {
                  @case ('PDF') { picture_as_pdf }
                  @case ('IMAGE') { image }
                  @case ('VIDEO') { movie }
                  @case ('OFFICE') { description }
                  @default { draft }
                }
              </span>
            </div>
            <div class="min-w-0">
              <h3 class="text-sm font-bold text-white truncate">{{ nombreArchivo() || 'Vista Previa de Documento' }}</h3>
              <div class="flex items-center gap-2 mt-0.5 text-[11px] text-slate-400">
                <span class="px-2 py-0.5 rounded bg-slate-800 text-slate-300 font-semibold uppercase">{{ categoria() }}</span>
                @if (version()) {
                  <span class="px-2 py-0.5 rounded bg-indigo-500/15 text-indigo-300 font-bold">v{{ version() }}</span>
                }
              </div>
            </div>
          </div>

          <div class="flex items-center gap-2 shrink-0">
            <!-- Controles de Imagen -->
            @if (categoria() === 'IMAGE' && objectUrl()) {
              <div class="flex items-center gap-1 mr-2 px-2 py-1 rounded-xl bg-slate-800/80 border border-slate-700">
                <button (click)="zoomOut()" title="Alejar"
                        class="p-1.5 rounded-lg text-slate-300 hover:text-white hover:bg-slate-700 transition-colors cursor-pointer">
                  <span class="material-symbols-outlined text-base">zoom_out</span>
                </button>
                <span class="text-xs font-mono text-slate-300 px-1.5 min-w-[46px] text-center">{{ zoomPercent() }}%</span>
                <button (click)="zoomIn()" title="Acercar"
                        class="p-1.5 rounded-lg text-slate-300 hover:text-white hover:bg-slate-700 transition-colors cursor-pointer">
                  <span class="material-symbols-outlined text-base">zoom_in</span>
                </button>
                <button (click)="rotar()" title="Rotar 90°"
                        class="p-1.5 rounded-lg text-slate-300 hover:text-white hover:bg-slate-700 transition-colors cursor-pointer">
                  <span class="material-symbols-outlined text-base">rotate_right</span>
                </button>
                <button (click)="resetVista()" title="Restablecer"
                        class="p-1.5 rounded-lg text-slate-300 hover:text-white hover:bg-slate-700 transition-colors cursor-pointer">
                  <span class="material-symbols-outlined text-base">restart_alt</span>
                </button>
              </div>
            }

            @if (canOpenInOnlyOffice()) {
              <button (click)="abrirEnOnlyOffice()"
                      class="flex items-center gap-1.5 px-3.5 py-2 rounded-xl text-xs font-bold bg-indigo-600 hover:bg-indigo-500 text-white shadow-lg shadow-indigo-600/25 transition-all cursor-pointer">
                <span class="material-symbols-outlined text-base">edit_document</span>
                Abrir en ONLYOFFICE
              </button>
            }

            <button (click)="descargar()"
                    class="flex items-center gap-1.5 px-3.5 py-2 rounded-xl text-xs font-bold bg-slate-800 hover:bg-slate-700 text-slate-200 border border-slate-700 transition-all cursor-pointer">
              <span class="material-symbols-outlined text-base">download</span>
              Descargar
            </button>

            <button (click)="cerrar()"
                    class="p-2 rounded-xl bg-slate-800/70 hover:bg-rose-500/20 text-slate-400 hover:text-rose-300 border border-slate-700/60 transition-all cursor-pointer">
              <span class="material-symbols-outlined text-lg">close</span>
            </button>
          </div>
        </div>

        <!-- BODY -->
        <div class="flex-1 bg-slate-950/60 flex items-center justify-center overflow-auto p-4 relative">
          @if (loading()) {
            <div class="flex flex-col items-center gap-3 text-slate-400">
              <div class="w-10 h-10 border-4 border-indigo-500/20 border-t-indigo-500 rounded-full animate-spin"></div>
              <span class="text-xs font-semibold uppercase tracking-wider">Cargando vista previa...</span>
            </div>
          } @else if (errorMsg()) {
            <div class="max-w-md text-center p-6 rounded-2xl bg-slate-900 border border-rose-500/30">
              <span class="material-symbols-outlined text-4xl text-rose-400 mb-2">error_outline</span>
              <p class="text-sm font-semibold text-white mb-1">No se pudo previsualizar en línea</p>
              <p class="text-xs text-slate-400 mb-4">{{ errorMsg() }}</p>
              <button (click)="descargar()"
                      class="px-4 py-2 rounded-xl text-xs font-bold bg-indigo-600 hover:bg-indigo-500 text-white cursor-pointer">
                Descargar archivo
              </button>
            </div>
          } @else {
            @switch (categoria()) {
              @case ('PDF') {
                @if (safePdfUrl()) {
                  <iframe [src]="safePdfUrl()!"
                          class="w-full h-full rounded-2xl border border-slate-800 bg-white"></iframe>
                }
              }
              @case ('IMAGE') {
                @if (objectUrl()) {
                  <div class="w-full h-full flex items-center justify-center overflow-auto">
                    <img [src]="objectUrl()!"
                         [alt]="nombreArchivo()"
                         [style.transform]="'scale(' + zoom() + ') rotate(' + rotation() + 'deg)'"
                         class="max-w-full max-h-full object-contain transition-transform duration-200 rounded-xl shadow-2xl select-none"/>
                  </div>
                }
              }
              @case ('VIDEO') {
                @if (videoStreamUrl()) {
                  <video controls autoplay
                         [src]="videoStreamUrl()!"
                         class="max-w-full max-h-full rounded-2xl border border-slate-800 shadow-2xl bg-black">
                    Tu navegador no soporta la reproducción directa de video.
                  </video>
                }
              }
              @case ('OFFICE') {
                <div class="max-w-lg w-full p-8 rounded-3xl bg-slate-900/90 border border-slate-800 text-center shadow-2xl">
                  <div class="w-16 h-16 mx-auto mb-4 rounded-2xl bg-indigo-500/15 border border-indigo-500/30 text-indigo-400 flex items-center justify-center">
                    <span class="material-symbols-outlined text-4xl">article</span>
                  </div>
                  <h4 class="text-lg font-bold text-white mb-2">{{ nombreArchivo() }}</h4>
                  <p class="text-xs text-slate-400 mb-6 leading-relaxed">
                    Documento editable de Office. Puedes abrirlo directamente en <strong>ONLYOFFICE Server</strong> para co-edición colaborativa con generación automática de versiones o descargarlo.
                  </p>
                  <div class="flex items-center justify-center gap-3">
                    @if (canOpenInOnlyOffice()) {
                      <button (click)="abrirEnOnlyOffice()"
                              class="px-5 py-2.5 rounded-xl text-xs font-bold bg-indigo-600 hover:bg-indigo-500 text-white shadow-lg cursor-pointer">
                        Editar / Colaborar en ONLYOFFICE
                      </button>
                    }
                    <button (click)="descargar()"
                            class="px-5 py-2.5 rounded-xl text-xs font-bold bg-slate-800 hover:bg-slate-700 text-slate-200 border border-slate-700 cursor-pointer">
                      Descargar copia
                    </button>
                  </div>
                </div>
              }
              @default {
                <div class="max-w-md w-full p-8 rounded-3xl bg-slate-900/90 border border-slate-800 text-center">
                  <span class="material-symbols-outlined text-4xl text-slate-500 mb-3">draft</span>
                  <h4 class="text-base font-bold text-white mb-2">{{ nombreArchivo() }}</h4>
                  <p class="text-xs text-slate-400 mb-5">Este formato no tiene vista previa directa en el navegador.</p>
                  <button (click)="descargar()"
                          class="px-5 py-2.5 rounded-xl text-xs font-bold bg-indigo-600 hover:bg-indigo-500 text-white cursor-pointer">
                    Descargar archivo
                  </button>
                </div>
              }
            }
          }
        </div>
      </div>
    </div>
  `
})
export class DocumentoPreviewComponent implements OnChanges, OnDestroy {
  private readonly onlyoffice = inject(OnlyOfficeService);
  private readonly sanitizer = inject(DomSanitizer);
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);

  /** ID de DocumentoVersionado o clave S3 / path de Archivo */
  fileKeyOrId = input.required<string>();
  /** ID real de DocumentoVersionado (cuando existe, habilita edición directa ONLYOFFICE) */
  documentoId = input<string | null>(null);
  nombreArchivo = input<string>('');
  version = input<number | null>(null);

  closed = output<void>();
  openedOnlyOffice = output<string>();

  loading = signal(false);
  errorMsg = signal<string | null>(null);
  categoria = signal<CategoriaPreview>('OTHER');
  objectUrl = signal<string | null>(null);
  safePdfUrl = signal<SafeResourceUrl | null>(null);
  videoStreamUrl = signal<string | null>(null);

  zoom = signal(1);
  rotation = signal(0);
  zoomPercent = () => Math.round(this.zoom() * 100);

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['fileKeyOrId'] || changes['nombreArchivo']) {
      this.cargarPreview();
    }
  }

  ngOnDestroy(): void {
    this.cleanupObjectUrl();
  }

  canOpenInOnlyOffice(): boolean {
    const docId = this.resolveDocumentoId();
    if (!docId) return false;
    const cat = this.categoria();
    return cat === 'OFFICE' || cat === 'PDF';
  }

  private resolveDocumentoId(): string | null {
    if (this.documentoId()) return this.documentoId();
    const raw = this.fileKeyOrId() || '';
    const cleaned = raw.replace(/^.*\/download\//, '').replace(/^.*\/preview\//, '');
    // UUID v4 pattern check for DocumentoVersionado IDs
    if (/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(cleaned)) {
      return cleaned;
    }
    return null;
  }

  private normalizeTargetKey(): string {
    const raw = this.fileKeyOrId() || '';
    return raw.replace(/^.*\/download\//, '').replace(/^.*\/preview\//, '').replace(/^\/+/, '');
  }

  private cargarPreview(): void {
    this.cleanupObjectUrl();
    this.errorMsg.set(null);
    this.videoStreamUrl.set(null);
    this.safePdfUrl.set(null);
    this.zoom.set(1);
    this.rotation.set(0);

    const cat = this.onlyoffice.getPreviewCategory(this.nombreArchivo() || this.fileKeyOrId());
    this.categoria.set(cat);

    const key = this.normalizeTargetKey();
    if (!key) {
      this.errorMsg.set('No se especificó identificador de archivo.');
      return;
    }

    if (cat === 'OFFICE' || cat === 'OTHER') {
      return;
    }

    if (cat === 'VIDEO') {
      const base = `${environment.apiUrl}/archivos/preview/${encodeURIComponent(key).replace(/%2F/g, '/')}`;
      this.onlyoffice.getDownloadTicket(key).subscribe({
        next: (ticket) => {
          this.videoStreamUrl.set(`${base}?dl_token=${encodeURIComponent(ticket.dlToken)}`);
        },
        error: () => {
          this.videoStreamUrl.set(base);
        }
      });
      return;
    }

    this.loading.set(true);
    this.onlyoffice.fetchPreviewBlob(key).subscribe({
      next: (blob) => {
        const url = URL.createObjectURL(blob);
        this.objectUrl.set(url);
        if (cat === 'PDF') {
          this.safePdfUrl.set(this.sanitizer.bypassSecurityTrustResourceUrl(url));
        }
        this.loading.set(false);
      },
      error: () => {
        // Respaldo: intentar vía /api/archivos/download/{key} para enlaces legados
        this.onlyoffice.fetchDownloadBlob(key).subscribe({
          next: (blob) => {
            const url = URL.createObjectURL(blob);
            this.objectUrl.set(url);
            if (cat === 'PDF') {
              this.safePdfUrl.set(this.sanitizer.bypassSecurityTrustResourceUrl(url));
            }
            this.loading.set(false);
          },
          error: (err) => {
            this.loading.set(false);
            this.errorMsg.set(err?.error?.message || 'El archivo físico no se encuentra disponible para previsualización.');
          }
        });
      }
    });
  }

  zoomIn() { this.zoom.update(z => Math.min(3, +(z + 0.25).toFixed(2))); }
  zoomOut() { this.zoom.update(z => Math.max(0.25, +(z - 0.25).toFixed(2))); }
  rotar() { this.rotation.update(r => (r + 90) % 360); }
  resetVista() { this.zoom.set(1); this.rotation.set(0); }

  abrirEnOnlyOffice() {
    const id = this.resolveDocumentoId();
    if (!id) return;
    this.openedOnlyOffice.emit(id);
    this.cerrar();
    this.router.navigate(['/onlyoffice-editor', id]);
  }

  descargar() {
    const key = this.normalizeTargetKey();
    const filename = this.nombreArchivo() || 'documento';
    this.onlyoffice.fetchDownloadBlob(key).subscribe({
      next: (blob) => {
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = filename;
        a.click();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
      },
      error: () => {
        window.open(`${environment.apiUrl}/archivos/download/${key}`, '_blank');
      }
    });
  }

  cerrar() {
    this.cleanupObjectUrl();
    this.closed.emit();
  }

  private cleanupObjectUrl() {
    const prev = this.objectUrl();
    if (prev) {
      URL.revokeObjectURL(prev);
      this.objectUrl.set(null);
    }
  }
}
