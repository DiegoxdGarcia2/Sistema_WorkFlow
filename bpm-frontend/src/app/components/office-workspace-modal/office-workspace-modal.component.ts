import {
  Component,
  EventEmitter,
  Input,
  OnInit,
  Output,
  inject,
  signal,
} from '@angular/core';
import { CommonModule } from '@angular/common';
import { OnlyOfficeService } from '../../services/onlyoffice.service';
import { OnlyofficeEditorComponent } from '../../pages/onlyoffice-editor/onlyoffice-editor.component';
import { EditorColaborativoComponent } from '../editor-colaborativo/editor-colaborativo.component';

@Component({
  selector: 'app-office-workspace-modal',
  standalone: true,
  imports: [CommonModule, OnlyofficeEditorComponent, EditorColaborativoComponent],
  template: `
    <div
      class="fixed inset-0 z-[105] flex items-center justify-center bg-slate-950/85 backdrop-blur-md p-3 sm:p-5"
      role="dialog"
      aria-modal="true"
      aria-label="Espacio de edición documental ONLYOFFICE">
      <div class="w-full max-w-7xl h-[92vh] rounded-3xl border border-slate-700/80 bg-slate-900 shadow-2xl flex flex-col overflow-hidden">
        <!-- Header -->
        <header class="px-5 py-3 bg-slate-950/90 border-b border-slate-800 flex flex-wrap items-center justify-between gap-3 shrink-0">
          <div class="flex items-center gap-3 min-w-0">
            <div class="w-9 h-9 rounded-xl bg-indigo-600/20 border border-indigo-500/35 flex items-center justify-center text-indigo-300 shrink-0">
              <span class="material-symbols-outlined text-[20px]">description</span>
            </div>
            <div class="min-w-0">
              <div class="flex items-center gap-2 flex-wrap">
                <h2 class="text-sm font-black text-white truncate max-w-md">{{ docNombre() || titulo }}</h2>
                @if (usingFallback()) {
                  <span class="px-2.5 py-0.5 rounded-full bg-amber-500/15 border border-amber-500/35 text-amber-300 text-[10px] font-bold">
                    Modo Respaldo TipTap (ONLYOFFICE offline)
                  </span>
                } @else if (!loading()) {
                  <span class="px-2.5 py-0.5 rounded-full bg-emerald-500/15 border border-emerald-500/35 text-emerald-300 text-[10px] font-bold">
                    ONLYOFFICE Colaborativo Activo
                  </span>
                }
              </div>
              <p class="text-[11px] text-slate-400 truncate">{{ fallbackReason() || 'Edición en tiempo real sincronizada con S3/GridFS y SHA-256' }}</p>
            </div>
          </div>

          <div class="flex items-center gap-2 shrink-0">
            @if (mode === 'BORRADOR' && tramiteId && !readOnly) {
              <button
                type="button"
                (click)="compilarPdf()"
                [disabled]="compilando()"
                class="flex items-center gap-1.5 px-3.5 py-2 rounded-xl bg-emerald-600 hover:bg-emerald-500 disabled:opacity-50 text-white text-xs font-bold transition-colors cursor-pointer">
                <span class="material-symbols-outlined text-[16px]">picture_as_pdf</span>
                {{ compilando() ? 'Compilando...' : 'Compilar PDF Oficial' }}
              </button>
            }

            @if (!usingFallback() && hasTiptapFallback()) {
              <button
                type="button"
                (click)="forzarTiptap('Cambio manual al editor TipTap')"
                class="px-3 py-2 rounded-xl bg-slate-800 hover:bg-slate-700 border border-slate-700 text-slate-200 text-xs font-semibold cursor-pointer">
                Usar TipTap
              </button>
            }

            <button
              type="button"
              (click)="closed.emit()"
              aria-label="Cerrar editor documental"
              class="px-3.5 py-2 rounded-xl bg-slate-800 hover:bg-rose-600/80 border border-slate-700 text-slate-200 hover:text-white text-xs font-bold transition-colors cursor-pointer">
              Cerrar
            </button>
          </div>
        </header>

        @if (statusToast()) {
          <div class="px-5 py-2 bg-indigo-500/15 border-b border-indigo-500/30 text-indigo-200 text-xs font-semibold flex items-center justify-between">
            <span>{{ statusToast() }}</span>
            <button type="button" (click)="statusToast.set(null)" class="text-xs underline cursor-pointer">Ocultar</button>
          </div>
        }

        <!-- Body -->
        <div class="flex-1 overflow-hidden relative bg-slate-950">
          @if (loading()) {
            <div class="absolute inset-0 flex flex-col items-center justify-center gap-3 z-20 bg-slate-950/90">
              <div class="w-10 h-10 border-4 border-indigo-500/20 border-t-indigo-500 rounded-full animate-spin"></div>
              <p class="text-xs font-bold uppercase tracking-widest text-indigo-300">Preparando espacio documental ONLYOFFICE...</p>
            </div>
          }

          @if (!loading() && !usingFallback() && documentoId()) {
            <app-onlyoffice-editor
              [embeddedDocumentoId]="documentoId()!"
              [embeddedTramiteId]="tramiteId || undefined"
              [embeddedMode]="true"
              (fallbackRequested)="forzarTiptap($event)"
              (closed)="closed.emit()">
            </app-onlyoffice-editor>
          }

          @if (!loading() && usingFallback() && hasTiptapFallback()) {
            <app-editor-colaborativo
              [tramiteId]="fallbackTramiteId() || undefined"
              [colaborativoDocId]="fallbackColaborativoDocId() || undefined"
              [readOnly]="readOnly"
              (onClose)="closed.emit()"
              (onSave)="saved.emit($event)">
            </app-editor-colaborativo>
          }

          @if (!loading() && usingFallback() && !hasTiptapFallback()) {
            <div class="h-full flex items-center justify-center p-8 text-center">
              <div class="max-w-md space-y-3">
                <span class="material-symbols-outlined text-4xl text-amber-400">cloud_off</span>
                <p class="text-sm font-bold text-white">ONLYOFFICE no disponible temporalmente</p>
                <p class="text-xs text-slate-400">{{ fallbackReason() || 'Verifica que el contenedor Document Server esté activo para editar este archivo Office.' }}</p>
              </div>
            </div>
          }
        </div>
      </div>
    </div>
  `,
})
export class OfficeWorkspaceModalComponent implements OnInit {
  @Input() mode: 'BORRADOR' | 'NOTA' | 'DOC' = 'BORRADOR';
  @Input() tramiteId?: string;
  @Input() targetDocumentoId?: string;
  @Input() titulo = 'Espacio Documental ONLYOFFICE';
  @Input() readOnly = false;
  @Output() closed = new EventEmitter<void>();
  @Output() saved = new EventEmitter<string>();

  private readonly onlyoffice = inject(OnlyOfficeService);

  readonly loading = signal(true);
  readonly usingFallback = signal(false);
  readonly fallbackReason = signal<string | null>(null);
  readonly documentoId = signal<string | null>(null);
  readonly docNombre = signal<string | null>(null);
  readonly compilando = signal(false);
  readonly statusToast = signal<string | null>(null);

  fallbackTramiteId(): string | null {
    return this.tramiteId || null;
  }

  fallbackColaborativoDocId(): string | null {
    if (this.mode === 'NOTA' && this.targetDocumentoId) {
      return this.targetDocumentoId;
    }
    return null;
  }

  hasTiptapFallback(): boolean {
    return !!(this.fallbackTramiteId() || this.fallbackColaborativoDocId());
  }

  ngOnInit(): void {
    if (this.mode === 'DOC' && this.targetDocumentoId) {
      this.documentoId.set(this.targetDocumentoId);
      this.loading.set(false);
      return;
    }

    if (this.mode === 'NOTA' && this.targetDocumentoId) {
      this.onlyoffice.openNotaOffice(this.targetDocumentoId).subscribe({
        next: (res) => this.applyWorkspaceResponse(res),
        error: (err) => this.forzarTiptap(err?.error?.message || 'Error abriendo nota colaborativa en ONLYOFFICE'),
      });
      return;
    }

    if (this.tramiteId) {
      this.onlyoffice.openBorradorOffice(this.tramiteId).subscribe({
        next: (res) => this.applyWorkspaceResponse(res),
        error: (err) => this.forzarTiptap(err?.error?.message || 'Error preparando borrador en ONLYOFFICE'),
      });
      return;
    }

    this.forzarTiptap('Identificador de trámite o documento no proporcionado.');
  }

  private applyWorkspaceResponse(res: any): void {
    this.loading.set(false);
    if (res?.nombre) this.docNombre.set(res.nombre);
    if (res?.documentoId) this.documentoId.set(res.documentoId);

    if (res?.onlyofficeAvailable && res?.documentoId && !res?.fallbackToTiptap) {
      this.usingFallback.set(false);
    } else {
      this.usingFallback.set(true);
      this.fallbackReason.set(res?.reason || 'Usando respaldo colaborativo TipTap automático.');
    }
  }

  forzarTiptap(reason: string): void {
    this.loading.set(false);
    this.usingFallback.set(true);
    this.fallbackReason.set(reason);
  }

  compilarPdf(): void {
    if (!this.tramiteId || this.compilando()) return;
    this.compilando.set(true);
    this.onlyoffice.compilarPdfDesdeOffice(this.tramiteId).subscribe({
      next: () => {
        this.compilando.set(false);
        this.statusToast.set('PDF oficial compilado y archivado en el Repositorio Documental con sello SHA-256.');
        this.saved.emit('PDF_COMPILED');
      },
      error: (err) => {
        this.compilando.set(false);
        this.statusToast.set(err?.error?.message || 'No se pudo compilar el PDF en este momento.');
      },
    });
  }
}
