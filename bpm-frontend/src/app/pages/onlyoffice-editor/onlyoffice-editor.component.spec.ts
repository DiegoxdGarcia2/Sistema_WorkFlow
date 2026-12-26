import { describe, it, expect, vi } from 'vitest';
import { Injector, runInInjectionContext } from '@angular/core';
import { Location } from '@angular/common';
import { ActivatedRoute } from '@angular/router';
import { of } from 'rxjs';
import { OnlyofficeEditorComponent } from './onlyoffice-editor.component';
import { OnlyOfficeService } from '../../services/onlyoffice.service';

describe('OnlyofficeEditorComponent', () => {
  it('triggers fallbackRequested automatically when ONLYOFFICE server is unavailable in embedded mode', () => {
    const ooMock = {
      getStatus: vi.fn().mockReturnValue(
        of({ enabled: false, onlyofficeAvailable: false, fallbackToTiptap: true, serverUrl: '', reason: 'ONLYOFFICE_DISABLED' })
      ),
      getEditorConfig: vi.fn(),
    };

    const injector = Injector.create({
      providers: [
        { provide: OnlyOfficeService, useValue: ooMock },
        { provide: Location, useValue: { back: vi.fn() } },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => null } } } },
      ],
    });

    const comp = runInInjectionContext(injector, () => new OnlyofficeEditorComponent());
    comp.embeddedMode = true;
    comp.embeddedDocumentoId = 'doc-123';
    comp.embeddedTramiteId = 'tr-123';

    const reasons: string[] = [];
    comp.fallbackRequested.subscribe((r) => reasons.push(r));

    comp.ngOnInit();

    expect(ooMock.getStatus).toHaveBeenCalledTimes(1);
    expect(ooMock.getEditorConfig).not.toHaveBeenCalled();
    expect(comp.serverUnavailable()).toBe(true);
    expect(reasons).toEqual(['ONLYOFFICE_DISABLED']);
  });
});
