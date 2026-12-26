import {
  Component,
  EventEmitter,
  Input,
  OnDestroy,
  Output,
  ChangeDetectorRef,
  inject,
  signal,
} from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { AiAction, AiAssistantService, ChatMessage } from '../../../services/ai-assistant.service';
import { ConfirmDialogService } from '../../../services/confirm-dialog.service';

export interface DesignerChatTurn {
  id: string;
  role: 'user' | 'assistant';
  content: string;
  appliedActionsCount?: number;
  sugerencias?: string[];
  preguntaClarificacion?: string | null;
  timestamp: string;
}

export type VoicePhase = 'idle' | 'listening' | 'thinking' | 'speaking';

@Component({
  selector: 'app-designer-ai-chat',
  standalone: true,
  imports: [CommonModule, FormsModule],
  template: `
    <div
      class="pointer-events-auto w-[23rem] sm:w-[26rem] max-h-[78vh] bg-slate-900/95 backdrop-blur-2xl border border-indigo-500/35 rounded-3xl shadow-2xl flex flex-col overflow-hidden text-slate-100"
      role="region"
      aria-label="Asistente conversacional de diseño BPMN">
      <!-- Header -->
      <div class="px-4 py-3 bg-gradient-to-r from-indigo-600/20 to-sky-500/15 border-b border-indigo-500/25 flex items-center justify-between gap-2 shrink-0">
        <div class="flex items-center gap-2.5 min-w-0">
          <div class="w-8 h-8 rounded-xl bg-gradient-to-br from-indigo-500 to-violet-600 flex items-center justify-center text-white shadow-lg shadow-indigo-500/30 shrink-0">
            <span class="material-symbols-outlined text-[18px]">auto_awesome</span>
          </div>
          <div class="min-w-0">
            <p class="text-xs font-black text-white truncate">Copiloto BPMN Conversacional</p>
            <p class="text-[10px] text-indigo-300/90 truncate">
              @if (voiceModeActive()) {
                Modo Voz Continuo · {{ voicePhaseLabel() }}
              } @else {
                Diagramación en vivo mientras conversas
              }
            </p>
          </div>
        </div>

        <div class="flex items-center gap-1 shrink-0">
          <button
            type="button"
            (click)="undoRequested.emit()"
            title="Deshacer último cambio"
            aria-label="Deshacer último cambio en el diagrama"
            class="p-1.5 rounded-lg text-slate-400 hover:text-white hover:bg-slate-800 transition-colors cursor-pointer">
            <span class="material-symbols-outlined text-[16px]">undo</span>
          </button>
          <button
            type="button"
            (click)="clearConversation()"
            title="Limpiar chat"
            aria-label="Limpiar historial de conversación"
            class="p-1.5 rounded-lg text-slate-400 hover:text-rose-300 hover:bg-slate-800 transition-colors cursor-pointer">
            <span class="material-symbols-outlined text-[16px]">delete_sweep</span>
          </button>
          <button
            type="button"
            (click)="closeRequested.emit()"
            aria-label="Minimizar asistente"
            class="p-1.5 rounded-lg text-slate-400 hover:text-white hover:bg-slate-800 transition-colors cursor-pointer">
            <span class="material-symbols-outlined text-[16px]">close</span>
          </button>
        </div>
      </div>

      <!-- Voice Live Bar -->
      @if (voiceModeActive()) {
        <div class="px-4 py-2.5 bg-indigo-950/80 border-b border-indigo-500/30 flex items-center justify-between gap-3 shrink-0">
          <div class="flex items-center gap-2.5 min-w-0">
            <span
              class="w-3 h-3 rounded-full shrink-0"
              [ngClass]="{
                'bg-rose-500 animate-ping': voicePhase() === 'listening',
                'bg-amber-400 animate-pulse': voicePhase() === 'thinking',
                'bg-emerald-400 animate-pulse': voicePhase() === 'speaking',
                'bg-slate-500': voicePhase() === 'idle'
              }"></span>
            <p class="text-[11px] font-semibold text-indigo-200 truncate">
              {{ interimTranscript() || voicePhaseLabel() }}
            </p>
          </div>
          <button
            type="button"
            (click)="stopVoiceMode()"
            class="px-2.5 py-1 rounded-lg bg-rose-600/90 hover:bg-rose-500 text-white text-[10px] font-bold uppercase tracking-wider shrink-0 cursor-pointer">
            Detener Voz
          </button>
        </div>
      }

      <!-- Message Thread -->
      <div
        class="flex-1 overflow-y-auto px-4 py-3 space-y-3 min-h-[220px]"
        role="log"
        aria-live="polite">
        @for (turn of messages(); track turn.id) {
          <div class="flex flex-col" [class.items-end]="turn.role === 'user'" [class.items-start]="turn.role === 'assistant'">
            <div
              class="max-w-[90%] rounded-2xl px-3.5 py-2.5 text-xs leading-relaxed shadow-sm"
              [ngClass]="turn.role === 'user'
                ? 'bg-indigo-600 text-white rounded-br-sm'
                : 'bg-slate-800/90 border border-slate-700/70 text-slate-100 rounded-bl-sm'">
              <p class="whitespace-pre-line">{{ turn.content }}</p>

              @if (turn.appliedActionsCount && turn.appliedActionsCount > 0) {
                <div class="mt-2 inline-flex items-center gap-1 px-2 py-0.5 rounded-full bg-emerald-500/20 border border-emerald-500/30 text-emerald-300 text-[10px] font-bold">
                  <span class="material-symbols-outlined text-[12px]">check_circle</span>
                  {{ turn.appliedActionsCount }} {{ turn.appliedActionsCount === 1 ? 'cambio aplicado al lienzo' : 'cambios aplicados al lienzo' }}
                </div>
              }

              @if (turn.preguntaClarificacion) {
                <p class="mt-2 text-[11px] text-sky-300 font-medium border-t border-slate-700/60 pt-1.5">
                  {{ turn.preguntaClarificacion }}
                </p>
              }
            </div>

            @if (turn.role === 'assistant' && turn.sugerencias && turn.sugerencias.length > 0) {
              <div class="mt-1.5 flex flex-wrap gap-1.5 max-w-[95%]">
                @for (sug of turn.sugerencias; track sug) {
                  <button
                    type="button"
                    (click)="sendPrompt(sug)"
                    [disabled]="isProcessing()"
                    class="px-2.5 py-1 rounded-full border border-indigo-500/35 bg-indigo-500/10 hover:bg-indigo-500/25 text-indigo-200 text-[10px] font-semibold transition-colors cursor-pointer">
                    {{ sug }}
                  </button>
                }
              </div>
            }
          </div>
        }

        @if (isProcessing()) {
          <div class="flex items-center gap-2 text-indigo-300 text-xs px-2 py-1">
            <span class="w-2 h-2 rounded-full bg-indigo-400 animate-bounce"></span>
            <span class="w-2 h-2 rounded-full bg-indigo-400 animate-bounce" style="animation-delay: 0.12s"></span>
            <span class="w-2 h-2 rounded-full bg-indigo-400 animate-bounce" style="animation-delay: 0.24s"></span>
            <span class="text-[11px] text-slate-400 ml-1">Razonando y actualizando el diagrama...</span>
          </div>
        }
      </div>

      <!-- Input Composer -->
      <div class="p-3 border-t border-slate-800 bg-slate-950/70 shrink-0 space-y-2">
        <div class="flex items-end gap-2">
          <textarea
            [(ngModel)]="draftText"
            (keydown)="onKeyDown($event)"
            [disabled]="isProcessing()"
            rows="2"
            aria-label="Mensaje para el copiloto de procesos"
            placeholder="Cuéntame cómo funciona el trámite o qué deseas modificar..."
            class="flex-1 px-3 py-2 text-xs bg-slate-900 border border-slate-700 rounded-2xl text-slate-100 placeholder-slate-500 focus:outline-none focus:border-indigo-500 resize-none"></textarea>

          <button
            type="button"
            (click)="toggleVoiceMode()"
            [attr.aria-label]="voiceModeActive() ? 'Detener modo voz' : 'Activar conversación por voz continua'"
            [title]="voiceModeActive() ? 'Detener modo voz' : 'Hablar en modo conversación continua (ChatGPT Voice)'"
            class="p-2.5 rounded-2xl border transition-all cursor-pointer shrink-0"
            [ngClass]="voiceModeActive()
              ? 'bg-rose-600 border-rose-400 text-white shadow-lg shadow-rose-500/30 animate-pulse'
              : 'bg-slate-800 border-slate-700 text-indigo-300 hover:bg-slate-700'">
            <span class="material-symbols-outlined text-[18px]">
              {{ voiceModeActive() ? 'mic_off' : 'graphic_eq' }}
            </span>
          </button>

          <button
            type="button"
            (click)="sendDraft()"
            [disabled]="!draftText.trim() || isProcessing()"
            aria-label="Enviar mensaje"
            class="p-2.5 rounded-2xl bg-indigo-600 hover:bg-indigo-500 disabled:opacity-40 disabled:bg-slate-700 text-white transition-all cursor-pointer shrink-0">
            <span class="material-symbols-outlined text-[18px]">send</span>
          </button>
        </div>
      </div>
    </div>
  `,
})
export class DesignerAiChatComponent implements OnDestroy {
  @Input() politicaId?: string;
  @Input() contextProvider?: () => any;
  @Output() actionsReceived = new EventEmitter<AiAction[]>();
  @Output() undoRequested = new EventEmitter<void>();
  @Output() closeRequested = new EventEmitter<void>();

  private readonly aiSvc = inject(AiAssistantService);
  private readonly cdr = inject(ChangeDetectorRef);
  private readonly confirmDialog = inject(ConfirmDialogService);

  readonly sessionId = `ds-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
  readonly messages = signal<DesignerChatTurn[]>([
    {
      id: 'welcome',
      role: 'assistant',
      content:
        '¡Hola! Cuéntame paso a paso cómo opera este proceso o dime qué áreas, tareas, compuertas o agentes IA necesitas y lo vamos diagramando juntos en vivo.',
      sugerencias: [
        'Crea un flujo básico con Inicio, Revisión y Fin',
        'Agrega un carril de Gerencia con firma',
        'Añade un Agente IA antes de aprobar',
      ],
      timestamp: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
    },
  ]);

  readonly isProcessing = signal(false);
  readonly voiceModeActive = signal(false);
  readonly voicePhase = signal<VoicePhase>('idle');
  readonly interimTranscript = signal('');

  draftText = '';
  private voiceTranscriptBuffer = '';
  private destroyed = false;

  voicePhaseLabel(): string {
    switch (this.voicePhase()) {
      case 'listening':
        return 'Escuchando tu voz...';
      case 'thinking':
        return 'Diseñando cambios en BPMN...';
      case 'speaking':
        return 'Respondiendo en voz alta...';
      default:
        return 'Modo voz listo';
    }
  }

  onKeyDown(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      this.sendDraft();
    }
  }

  sendDraft(): void {
    const text = this.draftText.trim();
    if (!text) return;
    this.draftText = '';
    this.sendPrompt(text, false);
  }

  sendPrompt(text: string, fromVoice = false): void {
    const clean = (text || '').trim();
    if (!clean || this.isProcessing()) return;

    const historySnapshot: ChatMessage[] = this.messages()
      .slice(-12)
      .map((m) => ({ role: m.role, content: m.content }));

    this.appendTurn({
      id: `u-${Date.now()}`,
      role: 'user',
      content: clean,
      timestamp: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
    });

    this.isProcessing.set(true);
    if (fromVoice) this.voicePhase.set('thinking');
    this.cdr.markForCheck();

    const contexto = this.contextProvider ? this.contextProvider() : undefined;
    const mode: 'CHAT' | 'VOICE' = fromVoice || this.voiceModeActive() ? 'VOICE' : 'CHAT';

    this.aiSvc.conversar(this.politicaId, clean, contexto, historySnapshot, this.sessionId, mode).subscribe({
      next: async (res) => {
        this.isProcessing.set(false);
        const acciones = Array.isArray(res.acciones) ? res.acciones : [];
        const applicable = acciones.filter((a) => a.tipo && a.tipo !== 'NOT_SUPPORTED');

        const hasDestructive = applicable.some((a) => this.isDestructiveAction(a));
        const needsConfirm = applicable.length > 0 && (res.necesitaConfirmacion === true || hasDestructive);

        let shouldEmit = applicable.length > 0;
        if (needsConfirm) {
          const summary = applicable
            .map((a) => `• ${a.tipo}${a.params?.nombre ? ': ' + a.params.nombre : ''}`)
            .join('\n');
          const confirmed = await this.confirmDialog.confirm({
            title: 'Confirmar cambios en el diagrama',
            message: `${res.preguntaClarificacion || 'El copiloto propone cambios que eliminan o requieren confirmación:'}\n\n${summary}\n\n¿Deseas aplicar estos cambios al lienzo?`,
            tone: hasDestructive ? 'danger' : 'warning',
            confirmLabel: 'Aplicar cambios',
            cancelLabel: 'Cancelar',
          });
          if (this.destroyed) return;
          if (!confirmed) {
            shouldEmit = false;
          }
        }

        if (shouldEmit) {
          this.actionsReceived.emit(applicable);
        }

        const appliedCount = shouldEmit ? applicable.length : 0;
        const baseReply = res.respuestaConversacional || res.explicacion || 'Diagrama actualizado.';
        const reply = needsConfirm && !shouldEmit
          ? `${baseReply}\n(Cambios cancelados por el usuario; el lienzo no fue modificado.)`
          : baseReply;

        this.appendTurn({
          id: `a-${Date.now()}`,
          role: 'assistant',
          content: reply,
          appliedActionsCount: appliedCount,
          sugerencias: res.sugerencias || [],
          preguntaClarificacion: res.preguntaClarificacion || null,
          timestamp: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
        });

        this.cdr.markForCheck();

        if (this.voiceModeActive() && !this.destroyed) {
          this.voicePhase.set('speaking');
          this.cdr.markForCheck();
          this.aiSvc.hablar(reply, () => {
            if (this.voiceModeActive() && !this.destroyed) {
              this.startVoiceTurn();
            } else {
              this.voicePhase.set('idle');
              this.cdr.markForCheck();
            }
          });
        }
      },
      error: () => {
        this.isProcessing.set(false);
        this.appendTurn({
          id: `err-${Date.now()}`,
          role: 'assistant',
          content: 'Tuve un inconveniente temporal para conectar con el copiloto IA. Puedes intentarlo de nuevo en un momento.',
          timestamp: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
        });
        if (this.voiceModeActive()) {
          this.stopVoiceMode();
        }
        this.cdr.markForCheck();
      },
    });
  }

  toggleVoiceMode(): void {
    if (this.voiceModeActive()) {
      this.stopVoiceMode();
    } else {
      this.voiceModeActive.set(true);
      this.startVoiceTurn();
    }
  }

  stopVoiceMode(): void {
    this.voiceModeActive.set(false);
    this.voicePhase.set('idle');
    this.interimTranscript.set('');
    this.voiceTranscriptBuffer = '';
    this.aiSvc.detenerEscucha();
    this.aiSvc.detenerHablar();
    this.cdr.markForCheck();
  }

  private async startVoiceTurn(): Promise<void> {
    if (!this.voiceModeActive() || this.destroyed) return;
    this.voicePhase.set('listening');
    this.interimTranscript.set('');
    this.voiceTranscriptBuffer = '';
    this.cdr.markForCheck();

    try {
      await this.aiSvc.empezarAEscuchar(
        (text, isFinal) => {
          if (!this.voiceModeActive()) return;
          this.interimTranscript.set(text);
          if (isFinal && text.trim()) {
            const spoken = text.trim();
            this.voiceTranscriptBuffer = '';
            this.aiSvc.detenerEscucha();
            const low = spoken.toLowerCase();
            if (low.includes('detener voz') || low.includes('salir de voz') || low === 'parar') {
              this.stopVoiceMode();
              return;
            }
            this.interimTranscript.set('');
            this.sendPrompt(spoken, true);
          }
          this.cdr.markForCheck();
        },
        (err) => {
          if (!this.voiceModeActive() || this.destroyed) return;
          if (err === 'no-speech' || err === 'aborted') {
            if (this.voicePhase() === 'listening') {
              this.startVoiceTurn();
            }
            return;
          }
          this.stopVoiceMode();
        },
        () => {
          if (!this.voiceModeActive() || this.destroyed || this.voicePhase() !== 'listening') return;
          if (this.voiceTranscriptBuffer) {
            const spoken = this.voiceTranscriptBuffer;
            this.voiceTranscriptBuffer = '';
            this.sendPrompt(spoken, true);
          } else {
            this.startVoiceTurn();
          }
        }
      );
    } catch {
      this.stopVoiceMode();
    }
  }

  private isDestructiveAction(action: AiAction): boolean {
    const tipo = (action?.tipo || '').toUpperCase();
    return (
      tipo === 'ELIMINAR_NODO' ||
      tipo === 'ELIMINAR_CALLE' ||
      tipo === 'ELIMINAR_TRANSICION' ||
      tipo.startsWith('ELIMINAR_') ||
      tipo.startsWith('LIMPIAR_')
    );
  }

  async clearConversation(): Promise<void> {
    const ok = await this.confirmDialog.confirm({
      title: 'Limpiar conversación',
      message: '¿Deseas reiniciar el historial del copiloto? El diagrama en el lienzo se conservará.',
      tone: 'warning',
      confirmLabel: 'Limpiar',
    });
    if (!ok) return;
    this.messages.set([
      {
        id: `welcome-${Date.now()}`,
        role: 'assistant',
        content: 'Historial reiniciado. ¿Qué modificamos o agregamos ahora al flujo BPMN?',
        sugerencias: ['Agregar tarea de verificación', 'Conectar nodos pendientes', 'Añadir decisión de rechazo'],
        timestamp: new Date().toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
      },
    ]);
    this.cdr.markForCheck();
  }

  private appendTurn(turn: DesignerChatTurn): void {
    this.messages.update((prev) => [...prev, turn]);
  }

  ngOnDestroy(): void {
    this.destroyed = true;
    this.stopVoiceMode();
  }
}
