import { describe, it, expect } from 'vitest';
import { TestBed } from '@angular/core/testing';
import { ConfirmDialogService } from './confirm-dialog.service';
import { ConfirmDialogComponent } from '../components/confirm-dialog/confirm-dialog.component';
import { TranslationService } from './translation.service';

describe('ConfirmDialogService', () => {
  it('resolves true when confirmed and clears state', async () => {
    const svc = new ConfirmDialogService();
    const pending = svc.confirm({
      title: 'Eliminar',
      message: '¿Confirmar acción?',
      tone: 'danger',
    });

    expect(svc.state()?.open).toBe(true);
    expect(svc.state()?.title).toBe('Eliminar');

    svc.resolve(true);
    const result = await pending;
    expect(result).toBe(true);
    expect(svc.state()).toBeNull();
  });

  it('supports alertOnly notifications', async () => {
    const svc = new ConfirmDialogService();
    const p = svc.alert('Guardado con éxito');
    expect(svc.state()?.alertOnly).toBe(true);
    svc.resolve(true);
    expect(await p).toBe(true);
  });

  it('renders localized default button labels from TranslationService when ES -> EN toggles', async () => {
    await TestBed.configureTestingModule({
      imports: [ConfirmDialogComponent],
    }).compileComponents();

    const fixture = TestBed.createComponent(ConfirmDialogComponent);
    const dialogSvc = TestBed.inject(ConfirmDialogService);
    const i18n = TestBed.inject(TranslationService);

    i18n.setLanguage('es');
    const pending = dialogSvc.confirm({
      title: 'Confirmar',
      message: '¿Continuar?',
    });
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Cancelar');
    expect(fixture.nativeElement.textContent).toContain('Confirmar');

    i18n.toggleLanguage();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Cancel');
    expect(fixture.nativeElement.textContent).toContain('Confirm');

    dialogSvc.resolve(false);
    await pending;
  });
});
