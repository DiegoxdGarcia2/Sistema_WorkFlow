import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { TranslationService } from '../../services/translation.service';

@Component({
  selector: 'app-not-found',
  standalone: true,
  imports: [RouterLink],
  template: `
    <main class="min-h-[80vh] flex items-center justify-center px-6 py-16">
      <div class="max-w-md w-full text-center rounded-3xl border border-slate-800 bg-slate-900/70 backdrop-blur-xl p-10 shadow-2xl">
        <div class="mx-auto w-16 h-16 rounded-2xl bg-indigo-500/15 border border-indigo-500/30 flex items-center justify-center text-indigo-400 mb-6">
          <span class="material-symbols-outlined text-4xl">explore_off</span>
        </div>
        <p class="text-xs font-bold uppercase tracking-widest text-indigo-400 mb-2">Error 404</p>
        <h1 class="text-2xl font-extrabold text-slate-100">{{ i18n.t('notFound.title') }}</h1>
        <p class="mt-3 text-sm text-slate-400">{{ i18n.t('notFound.desc') }}</p>
        <a
          routerLink="/inicio"
          class="mt-8 inline-flex items-center gap-2 px-5 py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-500 text-white text-sm font-semibold transition-colors">
          <span class="material-symbols-outlined text-[18px]">home</span>
          {{ i18n.t('notFound.back') }}
        </a>
      </div>
    </main>
  `,
})
export class NotFoundComponent {
  readonly i18n = inject(TranslationService);
}
