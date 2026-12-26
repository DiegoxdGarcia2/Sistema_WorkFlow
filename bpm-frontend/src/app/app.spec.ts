import { describe, it, expect, vi } from 'vitest';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { provideHttpClient } from '@angular/common/http';
import { TranslationService } from './services/translation.service';
import { AuthService } from './services/auth.service';
import { App } from './app';

describe('TranslationService & App Shell i18n', () => {
  it('toggles between Spanish and English dictionaries', () => {
    const i18n = new TranslationService();
    i18n.setLanguage('es');
    expect(i18n.t('notFound.title')).toBe('Ruta no encontrada');

    i18n.toggleLanguage();
    expect(i18n.lang()).toBe('en');
    expect(i18n.t('notFound.title')).toBe('Page not found');
  });

  it('updates rendered navbar text when ES -> EN language toggles', async () => {
    const authMock = {
      estaLogueado: () => true,
      usuario: () => ({
        id: 'u1',
        nombre: 'Ana',
        rol: 'ADMINISTRADOR',
        tenantNombre: 'SmartFlow',
      }),
      logout: vi.fn(),
    };

    await TestBed.configureTestingModule({
      imports: [App],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        { provide: AuthService, useValue: authMock },
      ],
    }).compileComponents();

    const router = TestBed.inject(Router);
    vi.spyOn(router, 'url', 'get').mockReturnValue('/designer');

    const i18n = TestBed.inject(TranslationService);
    i18n.setLanguage('es');

    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();

    const textEs = fixture.nativeElement.textContent;
    expect(textEs).toContain('BPM Inteligente');
    expect(textEs).toContain('Motor de Workflows');
    expect(textEs).toContain('Dashboard Analítico');
    expect(textEs).toContain('Diseñador');
    expect(textEs).toContain('Sitio Web');

    i18n.toggleLanguage();
    fixture.detectChanges();

    const textEn = fixture.nativeElement.textContent;
    expect(textEn).toContain('SmartFlow BPM');
    expect(textEn).toContain('Workflow Engine');
    expect(textEn).toContain('BI Analytics');
    expect(textEn).toContain('Designer');
    expect(textEn).toContain('Website');
  });
});
