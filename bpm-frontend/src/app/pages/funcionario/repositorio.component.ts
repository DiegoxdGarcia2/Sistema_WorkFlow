import { Component, OnInit, inject, signal, computed } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { RepositorioService } from '../../services/repositorio.service';
import { ArchivoService } from '../../services/archivo.service';
import { OnlyOfficeService, TipoPlantillaOffice } from '../../services/onlyoffice.service';
import { DocumentoPreviewComponent } from '../../components/documento-preview/documento-preview.component';
import { DocumentoPermisosDialogComponent } from '../../components/documento-permisos-dialog/documento-permisos-dialog.component';
import { OfficeWorkspaceModalComponent } from '../../components/office-workspace-modal/office-workspace-modal.component';
import { environment } from '../../../environments/environment';

type NivelActual = 'ROOT' | 'POLITICA' | 'CLIENTE' | 'TRAMITE';

@Component({
  selector: 'app-repositorio',
  standalone: true,
  imports: [CommonModule, FormsModule, DocumentoPreviewComponent, DocumentoPermisosDialogComponent, OfficeWorkspaceModalComponent],
  template: `
    <div class="h-full flex flex-col p-8 animate-in fade-in duration-500">
      
      <!-- HEADER & BREADCRUMBS -->
      <div class="flex flex-wrap items-center justify-between gap-4 mb-8">
        <div>
          <h1 class="text-3xl font-black text-slate-50 tracking-tight flex items-center gap-3">
            <svg xmlns="http://www.w3.org/2000/svg" width="32" height="32" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" class="text-indigo-400"><path d="M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z"/></svg>
            Repositorio Documental
          </h1>
          <p class="text-sm text-slate-400 mt-2 font-medium">Archivos centralizados por políticas, clientes, ONLYOFFICE colaborativo y visor multiformato.</p>
        </div>

        <div class="flex flex-wrap items-center gap-2">
          <button (click)="abrirModalNuevoOffice('word')"
                  class="flex items-center gap-1.5 px-3.5 py-2 rounded-xl text-xs font-bold bg-sky-600/20 hover:bg-sky-600/35 text-sky-300 border border-sky-500/30 transition-all cursor-pointer">
            <span class="material-symbols-outlined text-base">description</span>
            + Word
          </button>
          <button (click)="abrirModalNuevoOffice('excel')"
                  class="flex items-center gap-1.5 px-3.5 py-2 rounded-xl text-xs font-bold bg-emerald-600/20 hover:bg-emerald-600/35 text-emerald-300 border border-emerald-500/30 transition-all cursor-pointer">
            <span class="material-symbols-outlined text-base">table_view</span>
            + Excel
          </button>
          <button (click)="abrirModalNuevoOffice('powerpoint')"
                  class="flex items-center gap-1.5 px-3.5 py-2 rounded-xl text-xs font-bold bg-amber-600/20 hover:bg-amber-600/35 text-amber-300 border border-amber-500/30 transition-all cursor-pointer">
            <span class="material-symbols-outlined text-base">slideshow</span>
            + PowerPoint
          </button>
          <label class="flex items-center gap-1.5 px-3.5 py-2 rounded-xl text-xs font-bold bg-indigo-600 hover:bg-indigo-500 text-white shadow-lg shadow-indigo-600/20 transition-all cursor-pointer">
            <span class="material-symbols-outlined text-base">upload_file</span>
            {{ subiendoArchivo() ? 'Subiendo...' : 'Subir Archivo' }}
            <input type="file" class="hidden" (change)="onUploadArchivo($event)" [disabled]="subiendoArchivo()"/>
          </label>
        </div>
      </div>

      <!-- BREADCRUMBS GLASSMORPHISM -->
      <div class="mb-8 p-4 rounded-2xl bg-slate-900/50 backdrop-blur-xl border border-slate-800 shadow-xl flex items-center gap-3">
        <button (click)="goTo('ROOT')" 
                class="flex items-center gap-2 px-3 py-1.5 rounded-lg text-sm font-bold transition-all"
                [class]="nivel() === 'ROOT' ? 'bg-indigo-500/20 text-indigo-400' : 'text-slate-400 hover:text-slate-100 hover:bg-slate-800/50'">
          <svg xmlns="http://www.w3.org/2000/svg" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5"><path d="m3 9 9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/><polyline points="9 22 9 12 15 12 15 22"/></svg>
          Inicio
        </button>

        @if (nivel() !== 'ROOT') {
          <svg xmlns="http://www.w3.org/2000/svg" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" class="text-slate-600"><path d="m9 18 6-6-6-6"/></svg>
          <button (click)="goTo('POLITICA')" 
                  class="flex items-center gap-2 px-3 py-1.5 rounded-lg text-sm font-bold transition-all"
                  [class]="nivel() === 'POLITICA' ? 'bg-indigo-500/20 text-indigo-400' : 'text-slate-400 hover:text-slate-100 hover:bg-slate-800/50'">
            {{ seleccionPolitica() }}
          </button>
        }

        @if (nivel() === 'CLIENTE' || nivel() === 'TRAMITE') {
          <svg xmlns="http://www.w3.org/2000/svg" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" class="text-slate-600"><path d="m9 18 6-6-6-6"/></svg>
          <button (click)="goTo('CLIENTE')" 
                  class="flex items-center gap-2 px-3 py-1.5 rounded-lg text-sm font-bold transition-all"
                  [class]="nivel() === 'CLIENTE' ? 'bg-indigo-500/20 text-indigo-400' : 'text-slate-400 hover:text-slate-100 hover:bg-slate-800/50'">
            {{ seleccionCliente() }}
          </button>
        }

        @if (nivel() === 'TRAMITE') {
          <svg xmlns="http://www.w3.org/2000/svg" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" class="text-slate-600"><path d="m9 18 6-6-6-6"/></svg>
          <div class="flex items-center gap-2 px-3 py-1.5 rounded-lg text-sm font-bold bg-indigo-500/20 text-indigo-400">
            {{ seleccionTramite() }}
          </div>
        }
      </div>

      <!-- MAIN CONTENT AREA -->
      <div class="flex-1 overflow-y-auto custom-scrollbar pr-2">
        
        @if (loading()) {
          <div class="flex flex-col items-center justify-center py-32 animate-pulse">
            <div class="w-16 h-16 border-4 border-indigo-500/20 border-t-indigo-500 rounded-full animate-spin mb-8"></div>
            <h3 class="text-xs font-black text-indigo-400 uppercase tracking-[0.2em]">Sincronizando Repositorio...</h3>
          </div>
        } @else {
          
          <!-- NIVEL 1: POLITICAS -->
          @if (nivel() === 'ROOT') {
            <div class="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-6">
              @for (pol of politicas(); track pol) {
                <div (click)="entrarPolitica(pol)" 
                     class="group p-6 rounded-3xl bg-slate-900/40 border border-slate-800/60 hover:bg-indigo-500/5 hover:border-indigo-500/30 transition-all cursor-pointer shadow-xl ring-1 ring-white/5">
                  <div class="w-14 h-14 rounded-2xl bg-indigo-500/10 flex items-center justify-center text-indigo-400 mb-6 group-hover:scale-110 transition-transform shadow-[0_0_15px_rgba(99,102,241,0.2)]">
                    <svg xmlns="http://www.w3.org/2000/svg" width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5"><path d="M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z"/></svg>
                  </div>
                  <h3 class="text-lg font-black text-slate-50 tracking-tight mb-2">{{ pol }}</h3>
                  <p class="text-xs font-medium text-slate-500">{{ getClientesForPolitica(pol).length }} Clientes Registrados</p>
                </div>
              }
              @if (politicas().length === 0) {
                <div class="col-span-full py-20 text-center">
                  <div class="flex justify-center"><svg xmlns="http://www.w3.org/2000/svg" width="48" height="48" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" class="text-slate-600 mb-2"><path d="M4 20h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.93a2 2 0 0 1-1.66-.9l-.82-1.2A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2z"/></svg></div>
                  <p class="text-slate-400 font-medium">El repositorio está vacío.</p>
                </div>
              }
            </div>
          }

          <!-- NIVEL 2: CLIENTES -->
          @if (nivel() === 'POLITICA') {
            <div class="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-6 animate-in slide-in-from-bottom-4 duration-300">
              @for (cli of clientesActuales(); track cli) {
                <div (click)="entrarCliente(cli)" 
                     class="group p-6 rounded-3xl bg-slate-900/40 border border-slate-800/60 hover:bg-emerald-500/5 hover:border-emerald-500/30 transition-all cursor-pointer shadow-xl ring-1 ring-white/5">
                  <div class="w-14 h-14 rounded-2xl bg-emerald-500/10 flex items-center justify-center text-emerald-400 mb-6 group-hover:scale-110 transition-transform shadow-[0_0_15px_rgba(16,185,129,0.2)]">
                    <svg xmlns="http://www.w3.org/2000/svg" width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5"><path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"/><circle cx="9" cy="7" r="4"/><path d="M22 21v-2a4 4 0 0 0-3-3.87"/><path d="M16 3.13a4 4 0 0 1 0 7.75"/></svg>
                  </div>
                  <h3 class="text-lg font-black text-slate-50 tracking-tight mb-2 truncate">{{ cli }}</h3>
                  <p class="text-xs font-medium text-slate-500">{{ getTramitesCount(cli) }} Trámites / {{ getArchivosCount(cli) }} Archivos</p>
                </div>
              }
            </div>
          }

          <!-- NIVEL 3: TRAMITES -->
          @if (nivel() === 'CLIENTE') {
            <div class="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-6 animate-in slide-in-from-bottom-4 duration-300">
              @for (tra of tramitesActuales(); track tra) {
                @if (parseTramiteLabel(tra); as parsed) {
                  <div (click)="entrarTramite(tra)" 
                       class="group p-6 rounded-3xl bg-slate-900/40 border border-slate-800/60 hover:bg-sky-500/5 hover:border-sky-500/30 transition-all cursor-pointer shadow-xl ring-1 ring-white/5 flex flex-col justify-between">
                    <div>
                      <div class="flex items-center justify-between mb-6">
                        <div class="w-12 h-12 rounded-2xl bg-sky-500/10 flex items-center justify-center text-sky-400 group-hover:scale-110 transition-transform shadow-[0_0_15px_rgba(56,189,248,0.2)]">
                          <svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5"><path d="M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z"/></svg>
                        </div>
                        <span class="px-2.5 py-1 text-[10px] font-black rounded-lg uppercase tracking-wider border"
                              [class]="parsed.enCurso ? 'bg-amber-500/10 text-amber-400 border-amber-500/20' : 'bg-emerald-500/10 text-emerald-400 border-emerald-500/20'">
                          {{ parsed.enCurso ? 'En Curso' : 'Completado' }}
                        </span>
                      </div>
                      <h3 class="text-base font-black text-slate-50 tracking-tight mb-2 truncate" [title]="parsed.politica">
                        {{ parsed.politica }}
                      </h3>
                      <div class="text-[11px] font-mono text-indigo-400 mb-4 flex items-center gap-1.5">
                        <span class="text-slate-500 font-sans">Código:</span>
                        <span class="bg-indigo-500/10 px-2 py-0.5 rounded border border-indigo-500/20 font-bold">#{{ parsed.codigo }}</span>
                      </div>
                    </div>
                    <div class="space-y-2 text-xs text-slate-400 border-t border-slate-800/50 pt-4 mt-2">
                      <div class="flex items-center gap-2" [title]="parsed.fechas">
                        <svg xmlns="http://www.w3.org/2000/svg" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" class="text-slate-500 shrink-0"><rect width="18" height="18" x="3" y="4" rx="2" ry="2"/><line x1="16" x2="16" y1="2" y2="6"/><line x1="8" x2="8" y1="2" y2="6"/><line x1="3" x2="21" y1="10" y2="10"/></svg>
                        <span class="truncate">{{ parsed.fechas }}</span>
                      </div>
                      <div class="flex items-center gap-2 text-slate-500 font-medium">
                        <svg xmlns="http://www.w3.org/2000/svg" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" class="shrink-0"><path d="M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7Z"/><path d="M14 2v4a2 2 0 0 0 2 2h4"/><path d="M10 9H8"/><path d="M16 13H8"/><path d="M16 17H8"/></svg>
                        <span>{{ getArchivosCountForTramite(tra) }} Archivos</span>
                      </div>
                    </div>
                  </div>
                }
              }
            </div>
          }

          <!-- NIVEL 4: ARCHIVOS -->
          @if (nivel() === 'TRAMITE') {
            <!-- INFO COLABORACION PREMIUM -->
            <div class="mb-6 p-5 rounded-3xl bg-indigo-500/10 border border-indigo-500/20 shadow-lg flex flex-col sm:flex-row items-start sm:items-center justify-between gap-4">
              <div>
                <h4 class="text-sm font-bold text-white flex items-center gap-2">
                  <svg xmlns="http://www.w3.org/2000/svg" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" class="text-indigo-400"><path d="M14.5 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7.5L14.5 2z"/><polyline points="14 2 14 8 20 8"/></svg>
                  Colaboración Documental Activa
                </h4>
                <p class="text-xs text-slate-400 mt-1 font-medium">Trabaja y redacta informes en tiempo real sobre cada documento con tus compañeros de departamento.</p>
              </div>
            </div>

            <div class="grid grid-cols-1 xl:grid-cols-2 gap-4 animate-in slide-in-from-bottom-4 duration-300">
              @for (file of archivosActuales(); track file.id) {
                <div class="p-5 rounded-3xl bg-white/[0.02] border border-white/5 hover:bg-white/[0.04] transition-all flex flex-col sm:flex-row sm:items-center justify-between gap-4 group">
                  <div class="flex items-center gap-4 min-w-0">
                    <div class="w-12 h-12 rounded-xl bg-sky-500/10 flex items-center justify-center text-sky-400 border border-sky-500/20 shadow-lg group-hover:bg-sky-500 group-hover:text-white transition-all shrink-0">
                      <span class="material-symbols-outlined text-xl">
                        @if (onlyOfficeSvc.getPreviewCategory(file.nombreOriginal) === 'PDF') { picture_as_pdf }
                        @else if (onlyOfficeSvc.getPreviewCategory(file.nombreOriginal) === 'IMAGE') { image }
                        @else if (onlyOfficeSvc.getPreviewCategory(file.nombreOriginal) === 'VIDEO') { movie }
                        @else { description }
                      </span>
                    </div>
                    <div class="min-w-0">
                      <h4 class="text-sm font-bold text-slate-200 truncate max-w-[220px] sm:max-w-[300px]" [title]="file.nombreOriginal">{{ file.nombreOriginal }}</h4>
                      <div class="flex flex-wrap items-center gap-2 mt-1">
                        <span class="text-[9px] font-black text-indigo-300 bg-indigo-500/15 px-1.5 py-0.5 rounded uppercase tracking-widest">v{{ file.versionActual }}</span>
                        @if (file.clasificacion && file.clasificacion !== 'GENERAL') {
                          <span class="text-[9px] font-black text-amber-300 bg-amber-500/15 px-1.5 py-0.5 rounded uppercase">{{ file.clasificacion }}</span>
                        }
                        <span class="w-1 h-1 rounded-full bg-slate-700"></span>
                        <span class="text-[9px] text-slate-500 uppercase">{{ file.actualizadoEn | date:'mediumDate' }}</span>
                      </div>
                    </div>
                  </div>
                  <div class="flex flex-wrap items-center gap-1.5 shrink-0">
                    <button (click)="abrirPreview(file)"
                            title="Vista previa inline"
                            class="px-3 py-2 rounded-xl text-xs font-bold text-slate-200 bg-slate-800 hover:bg-slate-700 transition-all cursor-pointer flex items-center gap-1">
                      <span class="material-symbols-outlined text-sm">visibility</span>
                      Ver
                    </button>
                    @if (onlyOfficeSvc.isOfficeEditable(file.nombreOriginal) || onlyOfficeSvc.getPreviewCategory(file.nombreOriginal) === 'PDF') {
                      <button (click)="abrirEnOnlyOffice(file)"
                              class="px-3 py-2 rounded-xl text-xs font-bold text-white bg-emerald-600 hover:bg-emerald-500 shadow-lg shadow-emerald-600/20 transition-all cursor-pointer flex items-center gap-1">
                        <span class="material-symbols-outlined text-sm">edit_document</span>
                        ONLYOFFICE
                      </button>
                    }
                    <button (click)="abrirEditorColaborativo(file)"
                            title="Notas del departamento"
                            class="px-3 py-2 rounded-xl text-xs font-bold text-white bg-indigo-600 hover:bg-indigo-500 transition-all cursor-pointer">
                      Notas
                    </button>
                    <button (click)="docPermisosId.set(file.id)"
                            title="Gestionar permisos ACL"
                            class="p-2 rounded-xl text-slate-300 bg-slate-800/80 hover:bg-slate-700 border border-slate-700/60 transition-all cursor-pointer">
                      <span class="material-symbols-outlined text-sm">shield_person</span>
                    </button>
                    <button (click)="descargarArchivoSeguro(file)"
                       title="Descargar archivo"
                       class="p-2 rounded-xl text-slate-300 bg-slate-800/80 hover:bg-slate-700 border border-slate-700/60 transition-all cursor-pointer">
                      <span class="material-symbols-outlined text-sm">download</span>
                    </button>
                  </div>
                </div>
              }
            </div>
          }
        }
      </div>

      <!-- MODAL CREAR NUEVO DOCUMENTO OFFICE -->
      @if (mostrarModalNuevoOffice()) {
        <div class="fixed inset-0 z-50 flex items-center justify-center p-4 bg-slate-950/80 backdrop-blur-md"
             (click)="mostrarModalNuevoOffice.set(false)">
          <div class="w-full max-w-md rounded-3xl bg-slate-900 border border-slate-700/80 p-6 shadow-2xl space-y-5"
               (click)="$event.stopPropagation()">
            <div class="flex items-center justify-between">
              <h3 class="text-base font-black text-white flex items-center gap-2">
                <span class="material-symbols-outlined text-indigo-400">note_add</span>
                Crear Documento Colaborativo ONLYOFFICE
              </h3>
              <button (click)="mostrarModalNuevoOffice.set(false)" class="text-slate-400 hover:text-white cursor-pointer">
                <span class="material-symbols-outlined text-base">close</span>
              </button>
            </div>

            <div class="space-y-4">
              <div>
                <label class="block text-xs font-bold text-slate-300 mb-1.5">Tipo de archivo</label>
                <select [(ngModel)]="nuevoTipoOffice"
                        class="w-full px-3.5 py-2.5 rounded-xl bg-slate-950 border border-slate-700 text-sm text-white">
                  <option value="word">Documento Word (.docx)</option>
                  <option value="excel">Hoja de Cálculo Excel (.xlsx)</option>
                  <option value="powerpoint">Presentación PowerPoint (.pptx)</option>
                </select>
              </div>
              <div>
                <label class="block text-xs font-bold text-slate-300 mb-1.5">Nombre del archivo</label>
                <input type="text" [(ngModel)]="nuevoNombreOffice" placeholder="Ej: Informe_Tecnico"
                       class="w-full px-3.5 py-2.5 rounded-xl bg-slate-950 border border-slate-700 text-sm text-white focus:outline-none focus:border-indigo-500"/>
              </div>
              <div>
                <label class="block text-xs font-bold text-slate-300 mb-1.5">Clasificación de acceso</label>
                <select [(ngModel)]="nuevaClasificacionOffice"
                        class="w-full px-3.5 py-2.5 rounded-xl bg-slate-950 border border-slate-700 text-sm text-white">
                  <option value="GENERAL">GENERAL</option>
                  <option value="CONFIDENCIAL">CONFIDENCIAL</option>
                  <option value="CONTRATO">CONTRATO</option>
                </select>
              </div>
            </div>

            <div class="flex justify-end gap-3 pt-2">
              <button (click)="mostrarModalNuevoOffice.set(false)"
                      class="px-4 py-2 rounded-xl text-xs font-bold bg-slate-800 text-slate-300 cursor-pointer">
                Cancelar
              </button>
              <button (click)="crearDocumentoOffice()" [disabled]="creandoOffice()"
                      class="px-5 py-2 rounded-xl text-xs font-bold bg-indigo-600 hover:bg-indigo-500 text-white cursor-pointer">
                {{ creandoOffice() ? 'Creando...' : 'Crear y Abrir en ONLYOFFICE' }}
              </button>
            </div>
          </div>
        </div>
      }

      <!-- MODAL NOTAS EN ONLYOFFICE (con respaldo automático TipTap) -->
      @if (notaOfficeTarget()) {
        <app-office-workspace-modal
          mode="NOTA"
          [targetDocumentoId]="notaOfficeTarget()!.id"
          [titulo]="'Notas Colaborativas: ' + notaOfficeTarget()!.nombre"
          (closed)="notaOfficeTarget.set(null)">
        </app-office-workspace-modal>
      }

      <!-- MODAL PREVIEW MULTIFORMATO -->
      @if (docPreview()) {
        <app-documento-preview
          [fileKeyOrId]="docPreview()!.id"
          [documentoId]="docPreview()!.id"
          [nombreArchivo]="docPreview()!.nombreOriginal"
          [version]="docPreview()!.versionActual"
          (closed)="docPreview.set(null)">
        </app-documento-preview>
      }

      <!-- MODAL PERMISOS ACL -->
      @if (docPermisosId()) {
        <app-documento-permisos-dialog
          [documentoId]="docPermisosId()!"
          (closed)="docPermisosId.set(null)"
          (saved)="cargarDatos()">
        </app-documento-permisos-dialog>
      }
    </div>
  `
})
export class RepositorioComponent implements OnInit {
  private repoService = inject(RepositorioService);
  private archivoService = inject(ArchivoService);
  public onlyOfficeSvc = inject(OnlyOfficeService);
  private router = inject(Router);

  docPreview = signal<any | null>(null);
  docPermisosId = signal<string | null>(null);
  notaOfficeTarget = signal<{ id: string; nombre: string } | null>(null);
  subiendoArchivo = signal(false);
  mostrarModalNuevoOffice = signal(false);
  creandoOffice = signal(false);
  nuevoTipoOffice: TipoPlantillaOffice = 'word';
  nuevoNombreOffice = '';
  nuevaClasificacionOffice = 'GENERAL';

  loading = signal(true);
  data = signal<any>({}); // The full nested map
  
  nivel = signal<NivelActual>('ROOT');
  seleccionPolitica = signal<string | null>(null);
  seleccionCliente = signal<string | null>(null);
  seleccionTramite = signal<string | null>(null);

  politicas = computed(() => {
    return Object.keys(this.data() || {}).sort();
  });

  clientesActuales = computed(() => {
    const pol = this.seleccionPolitica();
    if (!pol) return [];
    return Object.keys(this.data()[pol] || {}).sort();
  });

  tramitesActuales = computed(() => {
    const pol = this.seleccionPolitica();
    const cli = this.seleccionCliente();
    if (!pol || !cli) return [];
    return Object.keys(this.data()[pol][cli] || {}).sort();
  });

  archivosActuales = computed(() => {
    const pol = this.seleccionPolitica();
    const cli = this.seleccionCliente();
    const tra = this.seleccionTramite();
    if (!pol || !cli || !tra) return [];
    return this.data()[pol][cli][tra] || [];
  });

  ngOnInit() {
    this.cargarDatos();
  }

  cargarDatos() {
    this.loading.set(true);
    this.repoService.getRepositorioDocumental().subscribe({
      next: (res) => {
        this.data.set(res.agrupacion || {});
        this.loading.set(false);
      },
      error: (err) => {
        console.error('Error cargando repositorio', err);
        this.loading.set(false);
      }
    });
  }

  abrirEditorColaborativo(file: any) {
    if (!file || !file.id) return;
    this.notaOfficeTarget.set({
      id: file.id,
      nombre: file.nombreOriginal || 'Notas Colaborativas',
    });
  }

  getClientesForPolitica(politica: string) {
    return Object.keys(this.data()[politica] || {});
  }

  getArchivosCount(cliente: string) {
    const pol = this.seleccionPolitica();
    if (!pol) return 0;
    const tramitesMap = this.data()[pol][cliente] || {};
    let count = 0;
    for (const key of Object.keys(tramitesMap)) {
      count += tramitesMap[key].length;
    }
    return count;
  }

  getTramitesCount(cliente: string) {
    const pol = this.seleccionPolitica();
    if (!pol) return 0;
    return Object.keys(this.data()[pol][cliente] || {}).length;
  }

  getArchivosCountForTramite(tramite: string) {
    const pol = this.seleccionPolitica();
    const cli = this.seleccionCliente();
    if (!pol || !cli) return 0;
    const arr = this.data()[pol][cli][tramite];
    return arr ? arr.length : 0;
  }

  parseTramiteLabel(label: string) {
    let politica = 'Trámite';
    let codigo = 'S/C';
    let fechas = 'Fecha desconocida';
    let enCurso = false;

    // Extract code in [#...]
    const codeMatch = label.match(/\[#([^\]]+)\]/);
    if (codeMatch) {
      codigo = codeMatch[1];
    }

    // Extract dates in (Desde ...) at the end of the label
    const datesMatch = label.match(/\(Desde (.*)\)\s*$/);
    if (datesMatch) {
      fechas = 'Desde ' + datesMatch[1];
      if (fechas.includes('En Curso')) {
        enCurso = true;
      }
    }

    // Extract policy name (everything between "Trámite de " and " [#")
    const polMatch = label.match(/Trámite de (.*?) \[#/);
    if (polMatch) {
      politica = polMatch[1];
    } else {
      // Fallback: remove date and code patterns
      politica = label.replace(/\[#.*?\]/, '').replace(/\(Desde.*?\)/, '').trim();
    }

    return { politica, codigo, fechas, enCurso };
  }

  entrarPolitica(pol: string) {
    this.seleccionPolitica.set(pol);
    this.nivel.set('POLITICA');
  }

  entrarCliente(cli: string) {
    this.seleccionCliente.set(cli);
    this.nivel.set('CLIENTE');
  }

  entrarTramite(tra: string) {
    this.seleccionTramite.set(tra);
    this.nivel.set('TRAMITE');
  }

  goTo(target: NivelActual) {
    this.nivel.set(target);
    if (target === 'ROOT') {
      this.seleccionPolitica.set(null);
      this.seleccionCliente.set(null);
      this.seleccionTramite.set(null);
    } else if (target === 'POLITICA') {
      this.seleccionCliente.set(null);
      this.seleccionTramite.set(null);
    } else if (target === 'CLIENTE') {
      this.seleccionTramite.set(null);
    }
  }

  getFileUrl(file: any): string {
    const currentVersion = file.versionActual;
    const revision = file.historial?.find((r: any) => r.version === currentVersion) || 
                     file.historial?.[file.historial.length - 1];
    const s3Key = revision?.s3Key || file.id || file._id;
    return environment.apiUrl.replace('/api', '') + `/api/archivos/download/${s3Key}`;
  }

  descargarArchivoSeguro(file: any) {
    const target = file?.id || file?._id;
    if (!target) return;
    this.onlyOfficeSvc.getDownloadTicket(target, 'download').subscribe({
      next: (ticket) => {
        const base = environment.apiUrl.replace('/api', '');
        window.open(`${base}${ticket.url}`, '_blank');
      },
      error: () => {
        this.onlyOfficeSvc.fetchDownloadBlob(target).subscribe({
          next: (blob) => {
            const url = URL.createObjectURL(blob);
            const a = document.createElement('a');
            a.href = url;
            a.download = file.nombreOriginal || 'archivo';
            a.click();
            setTimeout(() => URL.revokeObjectURL(url), 1000);
          }
        });
      }
    });
  }

  abrirPreview(file: any) {
    this.docPreview.set(file);
  }

  abrirEnOnlyOffice(file: any) {
    if (!file?.id) return;
    this.router.navigate(['/onlyoffice-editor', file.id]);
  }

  abrirModalNuevoOffice(tipo: TipoPlantillaOffice) {
    this.nuevoTipoOffice = tipo;
    this.nuevoNombreOffice = tipo === 'excel' ? 'Hoja_Calculo' : (tipo === 'powerpoint' ? 'Presentacion' : 'Documento_Trabajo');
    this.nuevaClasificacionOffice = 'GENERAL';
    this.mostrarModalNuevoOffice.set(true);
  }

  private getCurrentTramiteId(): string | undefined {
    const files = this.archivosActuales();
    if (files && files.length > 0 && files[0].tramiteId) {
      return files[0].tramiteId;
    }
    return undefined;
  }

  crearDocumentoOffice() {
    this.creandoOffice.set(true);
    const tramiteId = this.nivel() === 'TRAMITE' ? this.getCurrentTramiteId() : undefined;
    this.onlyOfficeSvc.createBlank(this.nuevoTipoOffice, this.nuevoNombreOffice, tramiteId, this.nuevaClasificacionOffice).subscribe({
      next: (created) => {
        this.creandoOffice.set(false);
        this.mostrarModalNuevoOffice.set(false);
        this.cargarDatos();
        if (created?.id) {
          this.router.navigate(['/onlyoffice-editor', created.id]);
        }
      },
      error: (err) => {
        this.creandoOffice.set(false);
        console.error('Error creando documento Office:', err);
      }
    });
  }

  onUploadArchivo(event: Event) {
    const input = event.target as HTMLInputElement;
    if (!input.files || input.files.length === 0) return;
    const file = input.files[0];
    this.subiendoArchivo.set(true);
    const tramiteId = this.nivel() === 'TRAMITE' ? this.getCurrentTramiteId() : undefined;
    this.archivoService.subirDocumentoGeneral(file, tramiteId).subscribe({
      next: () => {
        this.subiendoArchivo.set(false);
        input.value = '';
        this.cargarDatos();
      },
      error: (err) => {
        this.subiendoArchivo.set(false);
        input.value = '';
        console.error('Error subiendo archivo al repositorio:', err);
      }
    });
  }
}
