import { Component, OnInit, inject, input, output, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import {
  OnlyOfficeService,
  PermisoDocumentoDTO
} from '../../services/onlyoffice.service';
import { AuthService } from '../../services/auth.service';

@Component({
  selector: 'app-documento-permisos-dialog',
  standalone: true,
  imports: [CommonModule, FormsModule],
  template: `
    <div class="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-950/80 backdrop-blur-md"
         (click)="closed.emit()">
      <div class="w-full max-w-2xl rounded-3xl bg-slate-900 border border-slate-700/80 shadow-2xl overflow-hidden flex flex-col max-h-[88vh]"
           (click)="$event.stopPropagation()">

        <!-- HEADER -->
        <div class="px-6 py-4 bg-slate-950/70 border-b border-slate-800 flex items-center justify-between">
          <div>
            <h3 class="text-base font-bold text-white flex items-center gap-2">
              <span class="material-symbols-outlined text-indigo-400">shield_person</span>
              Permisos y Clasificación Documental
            </h3>
            <p class="text-xs text-slate-400 mt-0.5 truncate max-w-md">{{ nombreOriginal() }}</p>
          </div>
          <button (click)="closed.emit()"
                  class="p-2 rounded-xl bg-slate-800 hover:bg-slate-700 text-slate-300 cursor-pointer">
            <span class="material-symbols-outlined text-base">close</span>
          </button>
        </div>

        <!-- CONTENT -->
        <div class="p-6 overflow-y-auto space-y-5">
          @if (loading()) {
            <div class="py-12 flex flex-col items-center gap-3 text-slate-400">
              <div class="w-8 h-8 border-4 border-indigo-500/20 border-t-indigo-500 rounded-full animate-spin"></div>
              <span class="text-xs">Cargando reglas ACL...</span>
            </div>
          } @else {
            @if (errorMsg()) {
              <div class="p-3 rounded-xl bg-rose-500/15 border border-rose-500/30 text-xs text-rose-300">
                {{ errorMsg() }}
              </div>
            }

            <!-- Clasificación -->
            <div>
              <label class="block text-xs font-bold text-slate-300 uppercase tracking-wider mb-2">Clasificación de Seguridad</label>
              <select [(ngModel)]="clasificacion"
                      class="w-full px-3.5 py-2.5 rounded-xl bg-slate-950 border border-slate-700 text-sm text-white focus:outline-none focus:border-indigo-500">
                <option value="GENERAL">GENERAL (Colaboración abierta en tenant)</option>
                <option value="CONFIDENCIAL">CONFIDENCIAL (Solo sujetos autorizados explícitamente)</option>
                <option value="CONTRATO">CONTRATO (Acceso legal/restringido)</option>
              </select>
            </div>

            <!-- Agregar nueva regla -->
            <div class="p-4 rounded-2xl bg-slate-950/60 border border-slate-800 space-y-3">
              <span class="block text-xs font-bold text-indigo-300 uppercase tracking-wider">Agregar regla de acceso</span>
              <div class="grid grid-cols-1 sm:grid-cols-4 gap-2.5">
                <select [(ngModel)]="nuevoTipo" (ngModelChange)="nuevoSujetoId = ''"
                        class="px-3 py-2 rounded-xl bg-slate-900 border border-slate-700 text-xs text-white">
                  <option value="USER">Usuario</option>
                  <option value="DEPARTMENT">Departamento</option>
                  <option value="ROLE">Rol BPM</option>
                </select>

                @switch (nuevoTipo) {
                  @case ('USER') {
                    <select [(ngModel)]="nuevoSujetoId"
                            class="sm:col-span-2 px-3 py-2 rounded-xl bg-slate-900 border border-slate-700 text-xs text-white">
                      <option value="">Selecciona usuario...</option>
                      @for (u of usuarios(); track u.id) {
                        <option [value]="u.id">{{ u.nombre }} {{ u.apellido }} ({{ u.rol }})</option>
                      }
                    </select>
                  }
                  @case ('DEPARTMENT') {
                    <select [(ngModel)]="nuevoSujetoId"
                            class="sm:col-span-2 px-3 py-2 rounded-xl bg-slate-900 border border-slate-700 text-xs text-white">
                      <option value="">Selecciona departamento...</option>
                      @for (d of departamentos(); track d.id) {
                        <option [value]="d.id">{{ d.nombre }}</option>
                      }
                    </select>
                  }
                  @case ('ROLE') {
                    <select [(ngModel)]="nuevoSujetoId"
                            class="sm:col-span-2 px-3 py-2 rounded-xl bg-slate-900 border border-slate-700 text-xs text-white">
                      <option value="">Selecciona rol...</option>
                      <option value="ADMINISTRADOR">ADMINISTRADOR</option>
                      <option value="DISENADOR">DISENADOR</option>
                      <option value="FUNCIONARIO">FUNCIONARIO</option>
                      <option value="CLIENTE">CLIENTE</option>
                    </select>
                  }
                }

                <select [(ngModel)]="nuevoNivel"
                        class="px-3 py-2 rounded-xl bg-slate-900 border border-slate-700 text-xs text-white">
                  <option value="READ">READ (Solo lectura)</option>
                  <option value="WRITE">WRITE (Co-editar)</option>
                  <option value="ADMIN">ADMIN (Control total)</option>
                </select>
              </div>
              <div class="flex justify-end">
                <button (click)="agregarRegla()" [disabled]="!nuevoSujetoId"
                        class="px-4 py-1.5 rounded-xl text-xs font-bold bg-indigo-600 hover:bg-indigo-500 disabled:opacity-40 text-white cursor-pointer">
                  + Añadir regla
                </button>
              </div>
            </div>

            <!-- Lista de reglas activas -->
            <div>
              <span class="block text-xs font-bold text-slate-300 uppercase tracking-wider mb-2">
                Reglas activas ({{ permisos().length }})
              </span>
              @if (permisos().length === 0) {
                <p class="text-xs text-slate-500 italic py-4 text-center border border-dashed border-slate-800 rounded-2xl">
                  Sin reglas explícitas. Se aplican políticas por defecto según clasificación y calle BPM.
                </p>
              } @else {
                <div class="space-y-2">
                  @for (p of permisos(); track $index) {
                    <div class="flex items-center justify-between gap-3 px-4 py-2.5 rounded-xl bg-slate-950/70 border border-slate-800">
                      <div class="min-w-0">
                        <span class="text-[10px] font-bold uppercase px-2 py-0.5 rounded bg-slate-800 text-indigo-300 mr-2">{{ p.tipoSujeto }}</span>
                        <span class="text-xs font-semibold text-white">{{ resolveSujetoLabel(p) }}</span>
                      </div>
                      <div class="flex items-center gap-2 shrink-0">
                        <select [(ngModel)]="p.nivel"
                                class="px-2.5 py-1 rounded-lg bg-slate-900 border border-slate-700 text-xs text-slate-200">
                          <option value="READ">READ</option>
                          <option value="WRITE">WRITE</option>
                          <option value="ADMIN">ADMIN</option>
                        </select>
                        <button (click)="eliminarRegla($index)"
                                class="p-1.5 rounded-lg text-rose-400 hover:bg-rose-500/15 cursor-pointer">
                          <span class="material-symbols-outlined text-base">delete</span>
                        </button>
                      </div>
                    </div>
                  }
                </div>
              }
            </div>
          }
        </div>

        <!-- FOOTER -->
        <div class="px-6 py-4 bg-slate-950/70 border-t border-slate-800 flex items-center justify-end gap-3">
          <button (click)="closed.emit()"
                  class="px-4 py-2 rounded-xl text-xs font-bold bg-slate-800 hover:bg-slate-700 text-slate-300 cursor-pointer">
            Cancelar
          </button>
          <button (click)="guardar()" [disabled]="saving() || loading()"
                  class="px-5 py-2 rounded-xl text-xs font-bold bg-emerald-600 hover:bg-emerald-500 disabled:opacity-50 text-white cursor-pointer">
            {{ saving() ? 'Guardando...' : 'Guardar Permisos' }}
          </button>
        </div>
      </div>
    </div>
  `
})
export class DocumentoPermisosDialogComponent implements OnInit {
  private readonly onlyoffice = inject(OnlyOfficeService);
  private readonly auth = inject(AuthService);

  documentoId = input.required<string>();
  closed = output<void>();
  saved = output<any>();

  loading = signal(true);
  saving = signal(false);
  errorMsg = signal<string | null>(null);
  nombreOriginal = signal('');
  clasificacion = 'GENERAL';
  permisos = signal<PermisoDocumentoDTO[]>([]);
  usuarios = signal<any[]>([]);
  departamentos = signal<any[]>([]);

  nuevoTipo: 'USER' | 'DEPARTMENT' | 'ROLE' = 'USER';
  nuevoSujetoId = '';
  nuevoNivel: 'READ' | 'WRITE' | 'ADMIN' = 'WRITE';

  ngOnInit(): void {
    const tenantId = this.auth.usuario()?.tenantId;
    if (tenantId) {
      this.onlyoffice.getUsuariosTenant(tenantId).subscribe({
        next: (list) => this.usuarios.set(list || [])
      });
      this.onlyoffice.getDepartamentosTenant(tenantId).subscribe({
        next: (list) => this.departamentos.set(list || [])
      });
    }

    this.onlyoffice.getPermisos(this.documentoId()).subscribe({
      next: (res) => {
        this.nombreOriginal.set(res.nombreOriginal);
        this.clasificacion = res.clasificacion || 'GENERAL';
        this.permisos.set([...(res.permisos || [])]);
        this.loading.set(false);
      },
      error: (err) => {
        this.loading.set(false);
        this.errorMsg.set(err?.error?.message || 'No se pudieron cargar los permisos.');
      }
    });
  }

  agregarRegla(): void {
    if (!this.nuevoSujetoId) return;
    const current = [...this.permisos()];
    const existingIdx = current.findIndex(
      (p) => p.tipoSujeto === this.nuevoTipo && p.sujetoId === this.nuevoSujetoId
    );
    const nueva: PermisoDocumentoDTO = {
      tipoSujeto: this.nuevoTipo,
      sujetoId: this.nuevoSujetoId,
      nivel: this.nuevoNivel
    };
    if (existingIdx >= 0) {
      current[existingIdx] = nueva;
    } else {
      current.push(nueva);
    }
    this.permisos.set(current);
    this.nuevoSujetoId = '';
  }

  eliminarRegla(idx: number): void {
    this.permisos.update((list) => list.filter((_, i) => i !== idx));
  }

  resolveSujetoLabel(p: PermisoDocumentoDTO): string {
    if (p.tipoSujeto === 'USER') {
      const u = this.usuarios().find((item) => item.id === p.sujetoId);
      return u ? `${u.nombre || ''} ${u.apellido || ''} (${u.email})`.trim() : p.sujetoId;
    }
    if (p.tipoSujeto === 'DEPARTMENT') {
      const d = this.departamentos().find((item) => item.id === p.sujetoId);
      return d ? d.nombre : p.sujetoId;
    }
    return p.sujetoId;
  }

  guardar(): void {
    this.saving.set(true);
    this.errorMsg.set(null);
    this.onlyoffice.updatePermisos(this.documentoId(), this.clasificacion, this.permisos()).subscribe({
      next: (updated) => {
        this.saving.set(false);
        this.saved.emit(updated);
        this.closed.emit();
      },
      error: (err) => {
        this.saving.set(false);
        this.errorMsg.set(err?.error?.message || 'No tienes permiso ADMIN para modificar ACL.');
      }
    });
  }
}
