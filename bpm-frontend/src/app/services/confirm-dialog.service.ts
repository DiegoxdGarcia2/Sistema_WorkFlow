import { Injectable, signal } from '@angular/core';

export interface ConfirmDialogOptions {
  title: string;
  message: string;
  confirmLabel?: string;
  cancelLabel?: string;
  tone?: 'danger' | 'warning' | 'info';
  alertOnly?: boolean;
}

export interface ConfirmDialogState extends ConfirmDialogOptions {
  open: boolean;
}

@Injectable({ providedIn: 'root' })
export class ConfirmDialogService {
  readonly state = signal<ConfirmDialogState | null>(null);
  private resolver: ((accepted: boolean) => void) | null = null;

  confirm(options: ConfirmDialogOptions): Promise<boolean> {
    if (this.resolver) {
      this.resolver(false);
      this.resolver = null;
    }
    this.state.set({
      open: true,
      title: options.title,
      message: options.message,
      confirmLabel: options.confirmLabel,
      cancelLabel: options.cancelLabel,
      tone: options.tone ?? 'warning',
      alertOnly: !!options.alertOnly,
    });
    return new Promise<boolean>((resolve) => {
      this.resolver = resolve;
    });
  }

  alert(message: string, title = 'Aviso del sistema', tone: 'danger' | 'warning' | 'info' = 'info'): Promise<boolean> {
    return this.confirm({
      title,
      message,
      tone,
      alertOnly: true,
    });
  }

  resolve(accepted: boolean): void {
    const cb = this.resolver;
    this.resolver = null;
    this.state.set(null);
    if (cb) cb(accepted);
  }
}
