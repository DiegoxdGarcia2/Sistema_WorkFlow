import {
  Component,
  EventEmitter,
  Input,
  OnDestroy,
  OnInit,
  Output,
  inject,
  signal,
} from '@angular/core';
import { CommonModule, Location } from '@angular/common';
import { ActivatedRoute } from '@angular/router';
import { catchError, of } from 'rxjs';
import { OnlyOfficeService, OnlyOfficeConfigResponse } from '../../services/onlyoffice.service';
import { DocumentoPermisosDialogComponent } from '../../components/documento-permisos-dialog/documento-permisos-dialog.component';
import { EditorColaborativoComponent } from '../../components/editor-colaborativo/editor-colaborativo.component';
import { environment } from '../../../environments/environment';

declare var DocsAPI: any;

@Component({
  selector: 'app-onlyoffice-editor',
  standalone: true,
  imports: [CommonModule, DocumentoPermisosDialogComponent, EditorColaborativoComponent],
  template: `
    @if (activeTiptapFallbackTramiteId()) {
      <app-editor-colaborativo
        [tramiteId]="activeTiptapFallbackTramiteId()!"
        [readOnly]="docInfo()?.readOnly || false"
        (onClose)="volver()">
      </app-editor-colaborativo>
    } @else {
      <div
        class="flex flex-col bg-slate-950 text-slate-100 overflow-hidden"
        [class]="embeddedMode ? 'h-full w-full' : 'h-screen w-screen'">
        <!-- TOP TOOLBAR -->
        @if (!embeddedMode) {
          <header class="px-5 py-3 bg-slate-900/95 border-b border-slate-800 flex items-center justify-between gap-4 shrink-0">
            <div class="flex items-center gap-3 min-w-0">
              <button (click)="volver()"
                      class="flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-slate-800 hover:bg-slate-700 text-xs font-bold text-slate-200 cursor-pointer">
                <span class="material-symbols-outlined text-base">arrow_back</span>
                Volver
              </button>

              <div class="min-w-0">
                <div class="flex items-center gap-2">
                  <h1 class="text-sm font-black text-white truncate max-w-md">{{ docInfo()?.nombreOriginal || 'Editor ONLYOFFICE' }}</h1>
                  @if (docInfo()) {
                    <span class="px-2 py-0.5 rounded-md bg-indigo-500/20 text-indigo-300 border border-indigo-500/30 text-[11px] font-bold">
                      v{{ docInfo()!.versionActual }}
                    </span>
                    <span class="px-2 py-0.5 rounded-md text-[11px] font-bold border"
                          [class]="docInfo()!.readOnly ? 'bg-amber-500/15 text-amber-300 border-amber-500/30' : 'bg-emerald-500/15 text-emerald-300 border-emerald-500/30'">
                      {{ docInfo()!.readOnly ? 'Solo Lectura' : 'Co-Edición Activa' }}
                    </span>
                  }
                </div>
                <p class="text-[11px] text-slate-400">ONLYOFFICE Document Server · Guardado automático versionado con SHA-256</p>
              </div>
            </div>

            <div class="flex items-center gap-2 shrink-0">
              @if (docInfo()?.effectiveLevel === 'ADMIN') {
                <button (click)="mostrarPermisos.set(true)"
                        class="flex items-center gap-1.5 px-3.5 py-2 rounded-xl bg-slate-800 hover:bg-slate-700 border border-slate-700 text-xs font-bold text-slate-200 cursor-pointer">
                  <span class="material-symbols-outlined text-base text-indigo-400">shield_person</span>
                  Permisos
                </button>
              }

              <button (click)="toggleSidebar()"
                      class="flex items-center gap-1.5 px-3.5 py-2 rounded-xl bg-slate-800 hover:bg-slate-700 border border-slate-700 text-xs font-bold text-slate-200 cursor-pointer">
                <span class="material-symbols-outlined text-base text-emerald-400">history</span>
                Historial &amp; Auditoría
              </button>

              <button (click)="recargar()"
                      title="Recargar configuración y última versión"
                      class="flex items-center gap-1.5 px-3.5 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-500 text-xs font-bold text-white cursor-pointer">
                <span class="material-symbols-outlined text-base">refresh</span>
                Sincronizar Versión
              </button>
            </div>
          </header>
        }

        <!-- MAIN WORKSPACE -->
        <div class="flex-1 flex overflow-hidden relative">
          <!-- EDITOR CONTAINER -->
          <div class="flex-1 relative bg-slate-900">
            @if (loading()) {
              <div class="absolute inset-0 flex flex-col items-center justify-center gap-4 bg-slate-950/90 z-10">
                <div class="w-12 h-12 border-4 border-indigo-500/20 border-t-indigo-500 rounded-full animate-spin"></div>
                <p class="text-xs font-bold text-indigo-300 uppercase tracking-widest">Conectando con ONLYOFFICE Document Server...</p>
              </div>
            }

            @if (serverUnavailable()) {
              <div class="absolute inset-0 flex items-center justify-center p-6 bg-slate-950/95 z-10">
                <div class="max-w-xl w-full p-8 rounded-3xl bg-slate-900 border border-amber-500/40 shadow-2xl text-center space-y-4">
                  <div class="w-14 h-14 mx-auto rounded-2xl bg-amber-500/15 border border-amber-500/30 text-amber-400 flex items-center justify-center">
                    <span class="material-symbols-outlined text-3xl">cloud_off</span>
                  </div>
                  <h2 class="text-lg font-black text-white">ONLYOFFICE Document Server no disponible</h2>
                  <p class="text-xs text-slate-400 leading-relaxed">{{ errorMsg() }}</p>
                  <div class="flex flex-wrap items-center justify-center gap-3 pt-2">
                    @if (docInfo()?.tramiteId || embeddedTramiteId) {
                      <button (click)="activarFallbackTiptap()"
                              class="px-4 py-2 rounded-xl text-xs font-bold bg-emerald-600 hover:bg-emerald-500 text-white cursor-pointer">
                        Continuar en Editor Colaborativo (TipTap)
                      </button>
                    }
                    <button (click)="recargar()"
                            class="px-4 py-2 rounded-xl text-xs font-bold bg-indigo-600 hover:bg-indigo-500 text-white cursor-pointer">
                      Reintentar conexión
                    </button>
                    <button (click)="descargarCopia()"
                            class="px-4 py-2 rounded-xl text-xs font-bold bg-slate-800 hover:bg-slate-700 text-slate-200 border border-slate-700 cursor-pointer">
                      Descargar archivo
                    </button>
                  </div>
                </div>
              </div>
            }

            <div [id]="placeholderId" class="w-full h-full"></div>
          </div>

          <!-- HISTORIAL & AUDITORIA SIDEBAR -->
          @if (!embeddedMode && sidebarOpen()) {
            <aside class="w-80 md:w-96 bg-slate-950 border-l border-slate-800 flex flex-col overflow-hidden shrink-0">
              <div class="px-4 py-3 border-b border-slate-800 flex items-center justify-between">
                <h3 class="text-xs font-black uppercase tracking-wider text-slate-200">Versiones y Trazabilidad</h3>
                <button (click)="sidebarOpen.set(false)" class="text-slate-400 hover:text-white cursor-pointer">
                  <span class="material-symbols-outlined text-base">close</span>
                </button>
              </div>

              <div class="flex-1 overflow-y-auto p-4 space-y-5">
                <div>
                  <h4 class="text-[11px] font-bold text-indigo-400 uppercase tracking-wider mb-2.5">
                    Revisiones ({{ revisiones().length }})
                  </h4>
                  <div class="space-y-2">
                    @for (rev of revisiones(); track rev.version) {
                      <div class="p-3 rounded-xl bg-slate-900/90 border border-slate-800 text-xs space-y-1">
                        <div class="flex items-center justify-between">
                          <span class="font-bold text-white">Versión v{{ rev.version }}</span>
                          <span class="text-[10px] px-2 py-0.5 rounded bg-indigo-500/15 text-indigo-300 font-bold">{{ rev.accion }}</span>
                        </div>
                        <p class="text-[11px] text-slate-400">{{ rev.usuarioNombre || 'Sistema' }}</p>
                        <p class="text-[10px] text-slate-500">{{ rev.timestamp | date:'medium' }}</p>
                        @if (rev.sha256Hash) {
                          <p class="text-[10px] font-mono text-emerald-400/90 truncate" [title]="rev.sha256Hash">
                            SHA256: {{ rev.sha256Hash }}
                          </p>
                        }
                      </div>
                    }
                  </div>
                </div>

                <div>
                  <h4 class="text-[11px] font-bold text-emerald-400 uppercase tracking-wider mb-2.5">
                    Bitácora de Auditoría ({{ auditoria().length }})
                  </h4>
                  @if (auditoria().length === 0) {
                    <p class="text-xs text-slate-500 italic">Sin eventos recientes.</p>
                  } @else {
                    <div class="space-y-2">
                      @for (ev of auditoria(); track ev.id) {
                        <div class="p-2.5 rounded-xl bg-slate-900/60 border border-slate-800/80 text-[11px] space-y-1">
                          <div class="flex items-center justify-between gap-2">
                            <span class="font-bold text-emerald-300">{{ ev.accion }}</span>
                            <span class="text-[10px] text-slate-500">{{ ev.timestamp | date:'short' }}</span>
                          </div>
                          <p class="text-slate-300">{{ ev.usuarioNombre }}</p>
                          <p class="text-slate-400 text-[10px]">{{ ev.detalle }}</p>
                        </div>
                      }
                    </div>
                  }
                </div>
              </div>
            </aside>
          }
        </div>

        @if (mostrarPermisos() && documentoId()) {
          <app-documento-permisos-dialog
            [documentoId]="documentoId()!"
            (closed)="mostrarPermisos.set(false)"
            (saved)="recargar()">
          </app-documento-permisos-dialog>
        }
      </div>
    }
  `
})
export class OnlyofficeEditorComponent implements OnInit, OnDestroy {
  private readonly route = inject(ActivatedRoute);
  private readonly location = inject(Location);
  private readonly onlyoffice = inject(OnlyOfficeService);

  @Input() embeddedDocumentoId?: string;
  @Input() embeddedTramiteId?: string;
  @Input() embeddedMode = false;
  @Output() fallbackRequested = new EventEmitter<string>();
  @Output() closed = new EventEmitter<void>();

  readonly placeholderId = `onlyoffice-placeholder-${Math.random().toString(36).slice(2, 8)}`;

  documentoId = signal<string | null>(null);
  docInfo = signal<OnlyOfficeConfigResponse | null>(null);
  loading = signal(true);
  serverUnavailable = signal(false);
  errorMsg = signal<string>('');
  sidebarOpen = signal(false);
  mostrarPermisos = signal(false);
  revisiones = signal<any[]>([]);
  auditoria = signal<any[]>([]);
  activeTiptapFallbackTramiteId = signal<string | null>(null);

  private docEditorInstance: any = null;

  ngOnInit(): void {
    const id = this.embeddedDocumentoId || this.route.snapshot?.paramMap?.get('id') || null;
    this.documentoId.set(id);
    if (id) {
      this.inicializarEditor(id);
    } else {
      this.handleUnavailable('Identificador de documento no especificado.');
    }
  }

  ngOnDestroy(): void {
    this.destroyEditor();
  }

  private destroyEditor(): void {
    if (this.docEditorInstance && typeof this.docEditorInstance.destroyEditor === 'function') {
      try {
        this.docEditorInstance.destroyEditor();
      } catch {}
    }
    this.docEditorInstance = null;
  }

  private handleUnavailable(reason: string): void {
    this.loading.set(false);
    this.serverUnavailable.set(true);
    this.errorMsg.set(reason);
    if (this.embeddedMode) {
      this.fallbackRequested.emit(reason);
    }
  }

  inicializarEditor(id: string): void {
    this.loading.set(true);
    this.serverUnavailable.set(false);
    this.destroyEditor();

    this.onlyoffice.getStatus().pipe(
      catchError(() => of({ enabled: false, onlyofficeAvailable: false, fallbackToTiptap: true, serverUrl: '', reason: 'STATUS_UNREACHABLE' }))
    ).subscribe((status) => {
      const reachable = status?.onlyofficeAvailable ?? status?.reachable ?? status?.enabled;
      if (!reachable || status?.fallbackToTiptap) {
        this.handleUnavailable(status?.reason || 'ONLYOFFICE Document Server no responde. Activando respaldo TipTap.');
        return;
      }

      this.onlyoffice.getEditorConfig(id).subscribe({
        next: async (res) => {
          this.docInfo.set(res);
          this.cargarMetadatosHistorial(id);
          try {
            const targetServerUrl = environment.production ? environment.onlyofficeUrl : (res.serverUrl || environment.onlyofficeUrl);
            await Promise.race([
              this.onlyoffice.loadDocsApiScript(targetServerUrl),
              new Promise<void>((_, reject) => setTimeout(() => reject(new Error('Tiempo de espera agotado conectando con ONLYOFFICE.')), 8000)),
            ]);
            if (typeof DocsAPI === 'undefined') {
              throw new Error('DocsAPI no está definido tras cargar api.js.');
            }
            const configWithEvents = {
              ...res.config,
              events: {
                onAppReady: () => this.loading.set(false),
                onError: (evt: any) => {
                  this.handleUnavailable(`Error ONLYOFFICE (${evt?.data?.errorCode || 'desconocido'}): ${evt?.data?.errorDescription || 'Verifica conectividad Docker/JWT'}`);
                }
              }
            };
            this.docEditorInstance = new DocsAPI.DocEditor(this.placeholderId, configWithEvents);
            setTimeout(() => this.loading.set(false), 1200);
          } catch (err: any) {
            this.handleUnavailable(err?.message || 'No se pudo conectar con ONLYOFFICE Document Server.');
          }
        },
        error: (err) => {
          this.handleUnavailable(err?.error?.message || 'No autorizado o documento no encontrado.');
        }
      });
    });
  }

  activarFallbackTiptap(): void {
    const trId = this.docInfo()?.tramiteId || this.embeddedTramiteId;
    if (trId) {
      this.activeTiptapFallbackTramiteId.set(trId);
    }
  }

  private cargarMetadatosHistorial(id: string): void {
    if (this.embeddedMode) return;
    this.onlyoffice.getDocumento(id).subscribe({
      next: (doc) => {
        const list = [...(doc?.historial || [])].sort((a: any, b: any) => b.version - a.version);
        this.revisiones.set(list);
      }
    });
    this.onlyoffice.getAuditoria(id).subscribe({
      next: (logs) => this.auditoria.set(logs || [])
    });
  }

  toggleSidebar(): void {
    const next = !this.sidebarOpen();
    this.sidebarOpen.set(next);
    if (next && this.documentoId()) {
      this.cargarMetadatosHistorial(this.documentoId()!);
    }
  }

  recargar(): void {
    const id = this.documentoId();
    if (id) this.inicializarEditor(id);
  }

  descargarCopia(): void {
    const id = this.documentoId();
    if (!id) return;
    this.onlyoffice.fetchDownloadBlob(id).subscribe({
      next: (blob) => {
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = this.docInfo()?.nombreOriginal || 'documento';
        a.click();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
      }
    });
  }

  volver(): void {
    if (this.embeddedMode) {
      this.closed.emit();
      return;
    }
    this.location.back();
  }
}
