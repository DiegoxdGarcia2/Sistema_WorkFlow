import { Injectable, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable, tap } from 'rxjs';
import { environment } from '../../environments/environment';

export interface PlanCatalogItem {
  codigo: 'STARTER' | 'PRO' | 'ENTERPRISE';
  nombreComercial: string;
  precioMensualUsd: number;
  precioAnualUsd: number;
  precioMensualBob: number;
  precioAnualBob: number;
  maxUsuarios: number;
  maxPoliticasActivas: number;
  maxTramitesMes: number;
  maxStorageBytes: number;
  features: string[];
}

export interface UsageSummary {
  usuariosUsados: number;
  usuariosLimite: number;
  politicasActivas: number;
  politicasLimite: number;
  tramitesMes: number;
  tramitesMesLimite: number;
  storageBytesUsados: number;
  storageBytesLimite: number;
}

export interface HistorialSuscripcionItem {
  id: string;
  stripeInvoiceId?: string;
  stripeSessionId?: string;
  plan: string;
  intervalo: string;
  moneda: string;
  monto: number;
  estado: string;
  detalle: string;
  hostedInvoiceUrl?: string;
  invoicePdf?: string;
  cardBrand?: string;
  cardLast4?: string;
  titularTarjeta?: string;
  nitFacturacion?: string;
  emailFacturacion?: string;
  fecha: string;
}

export interface SubscriptionStatusResponse {
  tenant: any;
  uso: UsageSummary;
  planes: PlanCatalogItem[];
  historial: HistorialSuscripcionItem[];
  stripeLiveMode: boolean;
}

@Injectable({ providedIn: 'root' })
export class SubscriptionService {
  private readonly baseUrl = `${environment.apiUrl}/subscriptions`;

  status = signal<SubscriptionStatusResponse | null>(null);
  loading = signal(false);

  constructor(private http: HttpClient) {}

  getStatus(tenantId?: string): Observable<SubscriptionStatusResponse> {
    this.loading.set(true);
    const q = tenantId ? `?tenantId=${tenantId}` : '';
    return this.http.get<SubscriptionStatusResponse>(`${this.baseUrl}/status${q}`).pipe(
      tap({
        next: (res) => {
          this.status.set(res);
          this.loading.set(false);
        },
        error: () => this.loading.set(false),
      })
    );
  }

  createCheckout(payload: {
    tenantId?: string;
    plan: string;
    interval: 'MONTH' | 'YEAR';
    currency: 'USD' | 'BOB';
  }): Observable<any> {
    return this.http.post<any>(`${this.baseUrl}/checkout`, payload);
  }

  verifySession(
    tenantId: string | undefined,
    sessionId: string,
    paymentMeta?: {
      cardLast4?: string;
      cardBrand?: string;
      cardHolder?: string;
      nitFacturacion?: string;
      emailFacturacion?: string;
    }
  ): Observable<SubscriptionStatusResponse> {
    return this.http
      .post<SubscriptionStatusResponse>(`${this.baseUrl}/verify-session`, {
        tenantId,
        sessionId,
        ...(paymentMeta || {}),
      })
      .pipe(tap((res) => this.status.set(res)));
  }

  configureStripeKey(secretKey: string, webhookSecret?: string): Observable<any> {
    return this.http.post<any>(`${this.baseUrl}/configure-key`, { secretKey, webhookSecret });
  }

  openPortal(tenantId?: string): Observable<any> {
    return this.http.post<any>(`${this.baseUrl}/portal`, { tenantId });
  }

  toggleCancelAtPeriodEnd(tenantId: string | undefined, cancelarAlFinalizar: boolean): Observable<SubscriptionStatusResponse> {
    return this.http.post<SubscriptionStatusResponse>(`${this.baseUrl}/cancel`, { tenantId, cancelarAlFinalizar }).pipe(
      tap((res) => this.status.set(res))
    );
  }
}
