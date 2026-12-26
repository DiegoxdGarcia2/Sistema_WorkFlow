import { Injectable, signal } from '@angular/core';

export type SupportedLang = 'es' | 'en';

const DICTIONARY: Record<SupportedLang, Record<string, string>> = {
  es: {
    'app.title': 'BPM Inteligente',
    'app.subtitle': 'Motor de Workflows',
    'nav.admin': 'Admin',
    'nav.analytics': 'Dashboard Analítico',
    'nav.designer': 'Diseñador',
    'nav.funcionario': 'Funcionario',
    'nav.myRequests': 'Mis Trámites',
    'nav.tracking': 'Tracking',
    'nav.website': 'Sitio Web',
    'nav.theme': 'Personalizar Tema',
    'nav.logout': 'Cerrar Sesión',
    'common.confirm': 'Confirmar',
    'common.cancel': 'Cancelar',
    'common.understood': 'Entendido',
    'common.loading': 'Cargando...',
    'notFound.title': 'Ruta no encontrada',
    'notFound.desc': 'La página solicitada no existe o fue movida dentro de SmartFlow BPM.',
    'notFound.back': 'Volver al Inicio',
  },
  en: {
    'app.title': 'SmartFlow BPM',
    'app.subtitle': 'Workflow Engine',
    'nav.admin': 'Admin',
    'nav.analytics': 'BI Analytics',
    'nav.designer': 'Designer',
    'nav.funcionario': 'Operations',
    'nav.myRequests': 'My Requests',
    'nav.tracking': 'Tracking',
    'nav.website': 'Website',
    'nav.theme': 'Customize Theme',
    'nav.logout': 'Sign Out',
    'common.confirm': 'Confirm',
    'common.cancel': 'Cancel',
    'common.understood': 'Got it',
    'common.loading': 'Loading...',
    'notFound.title': 'Page not found',
    'notFound.desc': 'The requested route does not exist or has moved inside SmartFlow BPM.',
    'notFound.back': 'Back to Home',
  },
};

@Injectable({ providedIn: 'root' })
export class TranslationService {
  readonly lang = signal<SupportedLang>(this.loadInitialLang());

  private loadInitialLang(): SupportedLang {
    try {
      const saved = localStorage.getItem('bpm_lang');
      return saved === 'en' ? 'en' : 'es';
    } catch {
      return 'es';
    }
  }

  toggleLanguage(): void {
    const next: SupportedLang = this.lang() === 'es' ? 'en' : 'es';
    this.setLanguage(next);
  }

  setLanguage(lang: SupportedLang): void {
    this.lang.set(lang);
    try {
      localStorage.setItem('bpm_lang', lang);
    } catch {
      // ignore storage errors
    }
  }

  t(key: string): string {
    const current = this.lang();
    return DICTIONARY[current]?.[key] ?? DICTIONARY.es[key] ?? key;
  }
}
