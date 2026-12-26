import { describe, it, expect, vi } from 'vitest';
import { ChangeDetectorRef } from '@angular/core';
import { Injector, runInInjectionContext } from '@angular/core';
import { of } from 'rxjs';
import { DesignerAiChatComponent } from './designer-ai-chat.component';
import { AiAssistantService } from '../../../services/ai-assistant.service';
import { ConfirmDialogService } from '../../../services/confirm-dialog.service';

describe('DesignerAiChatComponent', () => {
  it('appends conversational turns and emits live canvas actions', () => {
    const aiMock = {
      conversar: vi.fn().mockReturnValue(
        of({
          explicacion: 'Calle creada',
          respuestaConversacional: 'Creé la calle Contabilidad en tu diagrama.',
          sugerencias: ['Agregar tarea en Contabilidad'],
          acciones: [{ tipo: 'CREAR_CALLE', params: { nombre: 'Contabilidad' } }],
        })
      ),
      hablar: vi.fn(),
      detenerEscucha: vi.fn(),
      detenerHablar: vi.fn(),
      empezarAEscuchar: vi.fn(),
    };

    const injector = Injector.create({
      providers: [
        { provide: AiAssistantService, useValue: aiMock },
        { provide: ConfirmDialogService, useValue: new ConfirmDialogService() },
        { provide: ChangeDetectorRef, useValue: { markForCheck: vi.fn(), detectChanges: vi.fn() } },
      ],
    });

    const comp = runInInjectionContext(injector, () => new DesignerAiChatComponent());
    const emitted: any[] = [];
    comp.actionsReceived.subscribe((acts) => emitted.push(...acts));

    comp.draftText = 'Crea una calle de Contabilidad';
    comp.sendDraft();

    expect(aiMock.conversar).toHaveBeenCalledTimes(1);
    expect(emitted.length).toBe(1);
    expect(emitted[0].tipo).toBe('CREAR_CALLE');
    const last = comp.messages()[comp.messages().length - 1];
    expect(last.role).toBe('assistant');
    expect(last.appliedActionsCount).toBe(1);
    expect(last.sugerencias).toContain('Agregar tarea en Contabilidad');
  });

  it('requires confirmation via ConfirmDialogService for destructive actions and cancels when declined', async () => {
    const aiMock = {
      conversar: vi.fn().mockReturnValue(
        of({
          explicacion: 'Eliminaré el nodo Revisión.',
          acciones: [{ tipo: 'ELIMINAR_NODO', params: { nombre: 'Revisión' } }],
        })
      ),
      hablar: vi.fn(),
      detenerEscucha: vi.fn(),
      detenerHablar: vi.fn(),
      empezarAEscuchar: vi.fn(),
    };
    const confirmSvc = new ConfirmDialogService();
    const confirmSpy = vi.spyOn(confirmSvc, 'confirm').mockResolvedValueOnce(false).mockResolvedValueOnce(true);

    const injector = Injector.create({
      providers: [
        { provide: AiAssistantService, useValue: aiMock },
        { provide: ConfirmDialogService, useValue: confirmSvc },
        { provide: ChangeDetectorRef, useValue: { markForCheck: vi.fn(), detectChanges: vi.fn() } },
      ],
    });

    const comp = runInInjectionContext(injector, () => new DesignerAiChatComponent());
    const emitted: any[] = [];
    comp.actionsReceived.subscribe((acts) => emitted.push(...acts));

    comp.sendPrompt('Elimina el nodo Revisión');
    await Promise.resolve();
    await Promise.resolve();

    expect(confirmSpy).toHaveBeenCalledTimes(1);
    expect(emitted.length).toBe(0);
    expect(comp.messages()[comp.messages().length - 1].appliedActionsCount).toBe(0);

    comp.sendPrompt('Elimina el nodo Revisión de nuevo');
    await Promise.resolve();
    await Promise.resolve();

    expect(confirmSpy).toHaveBeenCalledTimes(2);
    expect(emitted.length).toBe(1);
    expect(emitted[0].tipo).toBe('ELIMINAR_NODO');
  });

  it('requires confirmation when necesitaConfirmacion is true', async () => {
    const aiMock = {
      conversar: vi.fn().mockReturnValue(
        of({
          explicacion: 'Reordenaré las calles.',
          necesitaConfirmacion: true,
          acciones: [{ tipo: 'REORDENAR_CALLES', params: { nombresOrdenados: ['A', 'B'] } }],
        })
      ),
      hablar: vi.fn(),
      detenerEscucha: vi.fn(),
      detenerHablar: vi.fn(),
      empezarAEscuchar: vi.fn(),
    };
    const confirmSvc = new ConfirmDialogService();
    const confirmSpy = vi.spyOn(confirmSvc, 'confirm').mockResolvedValueOnce(true);

    const injector = Injector.create({
      providers: [
        { provide: AiAssistantService, useValue: aiMock },
        { provide: ConfirmDialogService, useValue: confirmSvc },
        { provide: ChangeDetectorRef, useValue: { markForCheck: vi.fn(), detectChanges: vi.fn() } },
      ],
    });

    const comp = runInInjectionContext(injector, () => new DesignerAiChatComponent());
    const emitted: any[] = [];
    comp.actionsReceived.subscribe((acts) => emitted.push(...acts));

    comp.sendPrompt('Reordena las calles');
    await Promise.resolve();
    await Promise.resolve();

    expect(confirmSpy).toHaveBeenCalledTimes(1);
    expect(emitted.length).toBe(1);
  });

  it('keeps continuous voice loop alive on no-speech/aborted and onEnd in listening phase', async () => {
    let capturedOnError: ((err: any) => void) | undefined;
    let capturedOnEnd: (() => void) | undefined;
    const aiMock = {
      conversar: vi.fn(),
      hablar: vi.fn(),
      detenerEscucha: vi.fn(),
      detenerHablar: vi.fn(),
      empezarAEscuchar: vi.fn().mockImplementation(async (_onRes, onErr, onEnd) => {
        capturedOnError = onErr;
        capturedOnEnd = onEnd;
      }),
    };

    const injector = Injector.create({
      providers: [
        { provide: AiAssistantService, useValue: aiMock },
        { provide: ConfirmDialogService, useValue: new ConfirmDialogService() },
        { provide: ChangeDetectorRef, useValue: { markForCheck: vi.fn(), detectChanges: vi.fn() } },
      ],
    });

    const comp = runInInjectionContext(injector, () => new DesignerAiChatComponent());
    comp.toggleVoiceMode();
    await Promise.resolve();

    expect(comp.voiceModeActive()).toBe(true);
    expect(comp.voicePhase()).toBe('listening');
    expect(aiMock.empezarAEscuchar).toHaveBeenCalledTimes(1);

    capturedOnError?.('no-speech');
    await Promise.resolve();
    expect(comp.voiceModeActive()).toBe(true);
    expect(aiMock.empezarAEscuchar).toHaveBeenCalledTimes(2);

    capturedOnEnd?.();
    await Promise.resolve();
    expect(comp.voiceModeActive()).toBe(true);
    expect(aiMock.empezarAEscuchar).toHaveBeenCalledTimes(3);
  });
});
