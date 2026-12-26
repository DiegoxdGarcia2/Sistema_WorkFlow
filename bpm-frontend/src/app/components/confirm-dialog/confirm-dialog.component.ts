import { Component, HostListener, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ConfirmDialogService } from '../../services/confirm-dialog.service';
import { TranslationService } from '../../services/translation.service';

@Component({
  selector: 'app-confirm-dialog',
  standalone: true,
  imports: [CommonModule],
  template: `
    @if (dialog.state(); as s) {
      <div
        class="fixed inset-0 z-[120] flex items-center justify-center bg-slate-950/70 backdrop-blur-sm p-4"
        role="dialog"
        aria-modal="true"
        [attr.aria-labelledby]="'confirm-dialog-title'"
        (click)="onBackdropClick($event)">
        <div class="w-full max-w-md rounded-2xl border border-slate-700/80 bg-slate-900 shadow-2xl p-6 text-slate-100 animate-in fade-in zoom-in-95 duration-150">
          <div class="flex items-start gap-3">
            <div
              class="w-10 h-10 rounded-xl flex items-center justify-center shrink-0"
              [ngClass]="{
                'bg-rose-500/20 text-rose-400': s.tone === 'danger',
                'bg-amber-500/20 text-amber-400': s.tone === 'warning',
                'bg-indigo-500/20 text-indigo-400': s.tone === 'info'
              }">
              <span class="material-symbols-outlined text-[22px]">
                {{ s.tone === 'danger' ? 'warning' : s.tone === 'warning' ? 'help' : 'info' }}
              </span>
            </div>
            <div class="flex-1 min-w-0">
              <h3 id="confirm-dialog-title" class="text-base font-bold text-slate-100">{{ s.title }}</h3>
              <p class="mt-2 text-sm text-slate-300 leading-relaxed whitespace-pre-line">{{ s.message }}</p>
            </div>
          </div>

          <div class="mt-6 flex items-center justify-end gap-2">
            @if (!s.alertOnly) {
              <button
                type="button"
                (click)="dialog.resolve(false)"
                class="px-4 py-2 rounded-xl text-xs font-semibold border border-slate-700 text-slate-300 hover:bg-slate-800 transition-colors cursor-pointer">
                {{ s.cancelLabel || i18n.t('common.cancel') }}
              </button>
            }
            <button
              type="button"
              (click)="dialog.resolve(true)"
              autofocus
              class="px-4 py-2 rounded-xl text-xs font-bold text-white transition-colors cursor-pointer"
              [ngClass]="{
                'bg-rose-600 hover:bg-rose-500': s.tone === 'danger',
                'bg-amber-600 hover:bg-amber-500': s.tone === 'warning',
                'bg-indigo-600 hover:bg-indigo-500': s.tone === 'info'
              }">
              {{ s.confirmLabel || (s.alertOnly ? i18n.t('common.understood') : i18n.t('common.confirm')) }}
            </button>
          </div>
        </div>
      </div>
    }
  `,
})
export class ConfirmDialogComponent {
  readonly dialog = inject(ConfirmDialogService);
  readonly i18n = inject(TranslationService);

  @HostListener('document:keydown.escape')
  onEscape(): void {
    if (this.dialog.state()?.open) {
      this.dialog.resolve(false);
    }
  }

  onBackdropClick(event: MouseEvent): void {
    if (event.target === event.currentTarget) {
      this.dialog.resolve(false);
    }
  }
}
