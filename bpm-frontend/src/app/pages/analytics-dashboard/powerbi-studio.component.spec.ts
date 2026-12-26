import { describe, it, expect, vi } from 'vitest';
import { Injector, runInInjectionContext } from '@angular/core';
import { DomSanitizer } from '@angular/platform-browser';
import { of } from 'rxjs';
import { PowerbiStudioComponent } from './powerbi-studio.component';
import { BiSemanticService } from '../../services/bi-semantic.service';
import { AuthService } from '../../services/auth.service';
import { ConfirmDialogService } from '../../services/confirm-dialog.service';

describe('PowerbiStudioComponent', () => {
  it('validates allowed Power BI Embed domains and rejects untrusted URLs', () => {
    const biMock = {
      baseUrl: 'http://localhost:8080/api/bi/v1',
      getSchema: vi.fn().mockReturnValue(of({ version: '1.0', model: 'Star', tables: [] })),
      listApiKeys: vi.fn().mockReturnValue(of([])),
      getPowerBiConfig: vi.fn().mockReturnValue(of({ embedUrl: '' })),
      savePowerBiConfig: vi.fn(),
    };
    const sanitizerMock = {
      bypassSecurityTrustResourceUrl: vi.fn((u: string) => u),
    };

    const injector = Injector.create({
      providers: [
        { provide: BiSemanticService, useValue: biMock },
        { provide: AuthService, useValue: { usuario: () => ({ rol: 'ADMINISTRADOR' }) } },
        { provide: DomSanitizer, useValue: sanitizerMock },
        { provide: ConfirmDialogService, useValue: new ConfirmDialogService() },
      ],
    });

    const comp = runInInjectionContext(injector, () => new PowerbiStudioComponent());
    comp.ngOnInit();

    comp.embedUrlInput = 'https://evil.example.com/phish';
    comp.guardarConfiguracionEmbed();

    expect(comp.embedError()).toContain('app.powerbi.com');
    expect(biMock.savePowerBiConfig).not.toHaveBeenCalled();
    expect(comp.isValidPowerBiUrl('https://app.powerbi.com/view?r=123')).toBe(true);
    expect(comp.isValidPowerBiUrl('https://app.fabric.microsoft.com/groups/1')).toBe(true);
    expect(comp.isValidPowerBiUrl('javascript:alert(1)')).toBe(false);
  });
});
